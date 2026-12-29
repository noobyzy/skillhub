package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Rank the first fused window before evidence selection. Never threshold scores. */
@Component
@ConditionalOnProperty(name = "skillhub.discovery.reranker.enabled", havingValue = "true")
class DiscoveryReranker {
    static final int WINDOW = 100;
    private static final int MAX_RESPONSE_BYTES = 128 * 1024;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private final String model;
    private final String secret;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    DiscoveryReranker(ObjectMapper mapper,
            @Value("${skillhub.discovery.reranker.endpoint}") URI endpoint,
            @Value("${skillhub.discovery.reranker.model}") String model,
            @Value("${skillhub.discovery.reranker.secret}") String secret,
            @Value("${skillhub.discovery.mode:lexical}") String mode,
            @Value("${skillhub.discovery.enabled:false}") boolean enabled,
            @Value("${skillhub.discovery.selector.enabled:false}") boolean selector) {
        if (!enabled || !selector || !"vector".equals(mode) || model.isBlank() || secret.isBlank()
                || !"http".equals(endpoint.getScheme()) || endpoint.getHost() == null
                || !Set.of("127.0.0.1", "[::1]").contains(endpoint.getHost()) || endpoint.getUserInfo() != null
                || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !"/v1/rerank".equals(endpoint.getPath())) {
            throw new IllegalArgumentException("Reranking requires vector discovery, a selector and an authenticated loopback rerank endpoint");
        }
        this.mapper = mapper;
        this.endpoint = endpoint;
        this.model = model;
        this.secret = secret;
    }

    String model() { return model; }

    List<Integer> rank(String task, List<String> documents) {
        if (documents.isEmpty()) return List.of();
        if (documents.size() > WINDOW) throw new DiscoveryUnavailableException();
        try {
            byte[] body = mapper.writeValueAsBytes(Map.of("query", task, "documents", documents,
                    "model", model, "top_n", documents.size(), "return_documents", false));
            var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json").header("Authorization", "Bearer " + secret)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200) throw new DiscoveryUnavailableException();
                byte[] bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new DiscoveryUnavailableException();
                var scores = mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(bytes).path("results");
                if (!scores.isArray() || scores.size() != documents.size()) throw new DiscoveryUnavailableException();
                var seen = new BitSet(documents.size());
                double[] values = new double[documents.size()];
                for (var entry : scores) {
                    var index = entry.path("index");
                    var score = entry.path("relevance_score");
                    if (!index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() < 0
                            || index.intValue() >= documents.size() || seen.get(index.intValue())
                            || !score.isNumber() || !Double.isFinite(score.doubleValue())) {
                        throw new DiscoveryUnavailableException();
                    }
                    seen.set(index.intValue());
                    values[index.intValue()] = score.doubleValue();
                }
                // Stable sort keeps the original RRF order on ties, regardless of provider response order.
                return IntStream.range(0, values.length).boxed()
                        .sorted(Comparator.comparingDouble((Integer i) -> values[i]).reversed()).toList();
            }
        } catch (IOException e) {
            throw new DiscoveryUnavailableException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DiscoveryUnavailableException();
        }
    }
}
