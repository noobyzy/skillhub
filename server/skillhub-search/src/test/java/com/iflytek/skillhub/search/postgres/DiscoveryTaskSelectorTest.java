package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryTaskSelectorTest {
    private static final List<DiscoveryTaskSelector.Candidate> CANDIDATES = List.of(
            new DiscoveryTaskSelector.Candidate("Deduplication", "Merge duplicate customer records."),
            new DiscoveryTaskSelector.Candidate("Data quality", "Report missing values for each column."));

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> output = new AtomicReference<>();
    private final AtomicReference<String> finishReason = new AtomicReference<>("stop");
    private final AtomicInteger choiceCount = new AtomicInteger(1);
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicReference<String> input = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger redirectedCalls = new AtomicInteger();
    private HttpServer server;
    private DiscoveryTaskSelector selector;

    @BeforeEach
    void startProvider() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                input.set(mapper.readTree(exchange.getRequestBody()).toString());
                if (output.get() == null) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                byte[] response = completion(output.get());
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.createContext("/v1/chat/completions/redirect", exchange -> {
            try (exchange) {
                redirectedCalls.incrementAndGet();
                exchange.sendResponseHeaders(503, -1);
            }
        });
        server.start();
        selector = new DiscoveryTaskSelector(mapper, "http://127.0.0.1:" + server.getAddress().getPort()
                + "/v1/chat/completions", "test-model", "", false, false);
    }

    @AfterEach
    void stopProvider() {
        server.stop(0);
    }

    @Test
    void acceptsBothCompleteAlternativesInModelOrder() throws Exception {
        output.set("""
                {"selections":[{"id":2,"evidence":"missing values for each column"},
                                {"id":1,"evidence":"Merge duplicate customer records"}]}
                """);
        String task = "给我一份有空值的字段列表，或者合并重复客户";
        assertThat(selector.select(task, CANDIDATES)).containsExactly(
                new DiscoveryTaskSelector.Selection(1, "missing values for each column"),
                new DiscoveryTaskSelector.Selection(0, "Merge duplicate customer records"));
        assertThat(authorization.get()).isEqualTo("Bearer discovery-local");
        var wire = mapper.readTree(input.get());
        assertThat(mapper.readTree(wire.path("messages").path(1).path("content").asText()).path("task").textValue()).isEqualTo(task);
        assertThat(wire.path("model").asText()).isEqualTo("test-model");
        assertThat(wire.path("max_tokens").asInt()).isEqualTo(4096);
        assertThat(wire.has("chat_template_kwargs")).isFalse();
        var format = wire.path("response_format");
        assertThat(format.path("type").asText()).isEqualTo("json_schema");
        assertThat(format.path("json_schema").path("strict").asBoolean()).isTrue();
        assertThat(format.path("json_schema").path("schema").at("/properties/selections/items/properties/id/type").asText())
                .isEqualTo("integer");
        assertThat(format.path("json_schema").path("schema")
                .at("/properties/selections/items/properties/evidence/maxLength").intValue()).isEqualTo(160);
    }

    @Test
    void sendsOptionalCredentialAndThinkingSettingToLoopbackOnly() throws Exception {
        var authenticated = new DiscoveryTaskSelector(mapper, "http://127.0.0.1:" + server.getAddress().getPort()
                + "/v1/chat/completions", "qwen3.8-flash", "relay-test", true, false);
        output.set("{\"selections\":[]}");
        assertThat(authenticated.select("Clean this spreadsheet", CANDIDATES)).isEmpty();
        assertThat(authorization.get()).isEqualTo("Bearer relay-test");
        assertThat(input.get()).doesNotContain("relay-test");
        assertThat(mapper.readTree(input.get()).path("model").asText()).isEqualTo("qwen3.8-flash");
        assertThat(mapper.readTree(input.get()).at("/chat_template_kwargs/enable_thinking").asBoolean(true)).isFalse();
        assertThatThrownBy(() -> new DiscoveryTaskSelector(mapper, "http://example.org/v1/chat/completions",
                "test-model", "relay-test", true, false)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsEmptySelectionButPropagatesProviderFailure() {
        output.set("{\"selections\":[]}");
        assertThat(selector.select("Verify whether the contract is enforceable", CANDIDATES)).isEmpty();
        output.set(null);
        assertThatThrownBy(() -> selector.select("Verify whether the contract is enforceable", CANDIDATES))
                .isInstanceOf(DiscoveryUnavailableException.class);
        assertThat(calls.get()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "null", "{\"selections\":[]} {}",
            "{\"selections\":[{\"id\":0,\"evidence\":\"Merge\"}]}",
            "{\"selections\":[{\"id\":1.0,\"evidence\":\"Merge\"}]}",
            "{\"selections\":[{\"id\":1,\"evidence\":\"Merge\"},{\"id\":1,\"evidence\":\"Merge\"}]}",
            "{\"selections\":[{\"id\":2,\"evidence\":\"Merge duplicate customer records\"}]}",
            "{\"selections\":[{\"id\":1,\"evidence\":\" \"}]}"})
    void rejectsInvalidOutputWithoutPresentingItAsNoMatch(String response) {
        output.set(response);
        assertThatThrownBy(() -> selector.select("Clean this spreadsheet", CANDIDATES))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {160, 161, 163, 200})
    void acceptsVerbatimQuotesThroughTheToleranceLimit(int length) {
        String quote = "📄" + "文".repeat(length - 1);
        var candidates = List.of(new DiscoveryTaskSelector.Candidate("Example", "Start " + quote + " end"));
        output.set("{\"selections\":[{\"id\":1,\"evidence\":\"" + quote + "\"}]}");
        assertThat(selector.select("Read this", candidates))
                .containsExactly(new DiscoveryTaskSelector.Selection(0, quote));
    }

    @Test
    void stillRequiresVerbatimEvidenceWithinTheToleranceRange() {
        String quote = "a".repeat(163);
        var candidates = List.of(new DiscoveryTaskSelector.Candidate("Example", "a".repeat(162) + "b"));
        output.set("{\"selections\":[{\"id\":1,\"evidence\":\"" + quote + "\"}]}");
        assertThatThrownBy(() -> selector.select("Read this", candidates))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @Test
    void rejectsLongQuotesEvenWhenTheProviderIgnoresTheSchema() {
        String quote = "a".repeat(201);
        var candidates = List.of(new DiscoveryTaskSelector.Candidate("Example", quote));
        output.set("{\"selections\":[{\"id\":1,\"evidence\":\"" + quote + "\"}]}");
        assertThatThrownBy(() -> selector.select("Read this", candidates))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @Test
    void rejectsLengthLimitedCompletion() {
        finishReason.set("length");
        output.set("{\"selections\":[]}");
        assertThatThrownBy(() -> selector.select("Clean this spreadsheet", CANDIDATES))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @Test
    void rejectsMultipleChoices() {
        choiceCount.set(2);
        output.set("{\"selections\":[]}");
        assertThatThrownBy(() -> selector.select("Clean this spreadsheet", CANDIDATES))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @Test
    void doesNotFollowProviderRedirects() {
        server.removeContext("/v1/chat/completions");
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "/v1/chat/completions/redirect");
                exchange.sendResponseHeaders(307, -1);
            }
        });
        assertThatThrownBy(() -> selector.select("Clean this spreadsheet", CANDIDATES))
                .isInstanceOf(DiscoveryUnavailableException.class);
        assertThat(redirectedCalls.get()).isZero();
    }

    private byte[] completion(String content) {
        try {
            var choices = new ArrayList<Map<String, Object>>();
            for (int i = 0; i < choiceCount.get(); i++) {
                choices.add(Map.of("index", i, "finish_reason", finishReason.get(),
                        "message", Map.of("role", "assistant", "content", content)));
            }
            return mapper.writeValueAsBytes(Map.of("id", "chatcmpl-test", "object", "chat.completion", "created", 1,
                    "model", "test-model", "choices", choices));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void malformedQuoteCannotDiscardIndependentValidEvidence() {
        output.set("""
                {"selections":[{"id":1,"evidence":"Merge duplicate customer records"},
                                {"id":2,"evidence":"a paraphrase"}]}
                """);
        assertThat(selector.select("Clean", CANDIDATES)).containsExactly(
                new DiscoveryTaskSelector.Selection(0, "Merge duplicate customer records"));
    }
}
