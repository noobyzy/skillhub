package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryRerankerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<String> reply = new AtomicReference<>("");
    private final AtomicReference<String> input = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private DiscoveryReranker ranker;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/rerank", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                input.set(mapper.readTree(exchange.getRequestBody()).toString());
                byte[] body = reply.get().getBytes(StandardCharsets.UTF_8);
                if (status.get() == 307) exchange.getResponseHeaders().set("Location", "/v1/rerank");
                exchange.sendResponseHeaders(status.get(), body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        ranker = new DiscoveryReranker(mapper, URI.create("http://127.0.0.1:" + server.getAddress().getPort()
                + "/v1/rerank"), "test-model", "local-test", "vector", true, true);
    }

    @AfterEach
    void stop() { server.stop(0); }

    @Test
    void recoversPositionsFromShuffledScoresAndKeepsTiesInRecallOrder() throws Exception {
        reply.set("""
                {"results":[{"index":1,"relevance_score":-2},{"index":2,"relevance_score":0.5},
                            {"index":0,"relevance_score":-2}]}
                """);
        var docs = List.of("A\nSummary", "B\nSummary", "C\nSummary");
        assertThat(ranker.rank("extract tasks", docs)).containsExactly(2, 0, 1);
        var request = mapper.readTree(input.get());
        assertThat(request.size()).isEqualTo(5);
        assertThat(request.path("model").asText()).isEqualTo("test-model");
        assertThat(request.path("query").asText()).isEqualTo("extract tasks");
        assertThat(request.path("documents")).isEqualTo(mapper.valueToTree(docs));
        assertThat(request.path("top_n").asInt()).isEqualTo(3);
        assertThat(request.path("return_documents").asBoolean(true)).isFalse();
        assertThat(authorization.get()).isEqualTo("Bearer local-test");
        assertThat(input.get()).doesNotContain("local-test");
    }

    @Test
    void skipsEmptyAndRefusesOversizeBatchesBeforeIo() {
        assertThat(ranker.rank("task", List.of())).isEmpty();
        assertThatThrownBy(() -> ranker.rank("task", Collections.nCopies(101, "A")))
                .isInstanceOf(DiscoveryUnavailableException.class);
        assertThat(calls.get()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{}", "bad", "{\"results\":[]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.4},{\"index\":0,\"relevance_score\":0.5}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.4},{\"index\":2,\"relevance_score\":0.5}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.4},{\"index\":1,\"relevance_score\":\"0.5\"}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.4},{\"index\":1,\"relevance_score\":1E900}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.4},{\"index\":1,\"relevance_score\":1}]} {}"})
    void rejectsMalformedPartialAndAmbiguousResponses(String body) {
        reply.set(body);
        assertThatThrownBy(() -> ranker.rank("task", List.of("A", "B")))
                .isInstanceOf(DiscoveryUnavailableException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {307, 503})
    void neitherRetriesNorFollowsRedirects(int code) {
        status.set(code);
        reply.set("{}");
        assertThatThrownBy(() -> ranker.rank("task", List.of("A")))
                .isInstanceOf(DiscoveryUnavailableException.class);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void boundsResponsesAndRejectsIncompatibleConfiguration() {
        reply.set(" ".repeat(131073) + "{\"results\":[{\"index\":0,\"relevance_score\":1}]}");
        assertThatThrownBy(() -> ranker.rank("task", List.of("A")))
                .isInstanceOf(DiscoveryUnavailableException.class);
        URI local = URI.create("http://127.0.0.1:981/v1/rerank");
        assertThatThrownBy(() -> new DiscoveryReranker(mapper, local, "m", "s", "vector", true, false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiscoveryReranker(mapper, local, "m", "s", "lexical", true, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiscoveryReranker(mapper, local, "m", "", "vector", true, true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DiscoveryReranker(mapper, URI.create("http://example.org/v1/rerank"),
                "m", "s", "vector", true, true)).isInstanceOf(IllegalArgumentException.class);
    }
}
