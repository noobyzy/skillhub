package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
import static com.iflytek.skillhub.search.postgres.DiscoveryModelSettings.Kind.*;

class DiscoveryModelSettingsTest {
    @TempDir Path dir;
    private final ObjectMapper mapper = new ObjectMapper();
    private DiscoveryModelSettings load() throws Exception {
        var env = new MockEnvironment().withProperty("skillhub.discovery.settings-dir", dir.toString())
                .withProperty("skillhub.discovery.settings-key", Base64.getEncoder().encodeToString(new byte[32]))
                .withProperty("skillhub.discovery.embedding.dimensions", "512")
                .withProperty("skillhub.discovery.embedding.endpoint", "http://127.0.0.1:981/v1/embeddings")
                .withProperty("skillhub.discovery.embedding.model", "encoder")
                .withProperty("skillhub.discovery.selector.endpoint", "http://127.0.0.1:981/v1/chat/completions")
                .withProperty("skillhub.discovery.selector.model", "selector");
        return new DiscoveryModelSettings(mapper, env);
    }

    @Test
    void restoresOneMinuteLlmDefaultWithoutOverwritingSavedTimeoutOrChangingEmbeddings() throws Exception {
        var models = load();
        assertThat(models.view(llm).timeoutSeconds()).isEqualTo(60);
        assertThat(models.view(embedding).timeoutSeconds()).isEqualTo(30);
        var saved = models.update(llm, "https://provider.example/v1", "chat", "fake", 2, 13,
                "default", false, () -> {});
        var reloaded = load();
        assertThat(reloaded.view(llm).timeoutSeconds()).isEqualTo(13);
        var reset = reloaded.update(llm, null, null, null, 0, 0, saved.revision(), true, () -> {});
        assertThat(reset.timeoutSeconds()).isEqualTo(60);
        assertThat(reloaded.view(embedding).timeoutSeconds()).isEqualTo(30);
    }

    @Test
    void encryptedOverridesSurviveRestartAndRetainASeparateIndexSpace() throws Exception {
        var models = load();
        String secret = "fake-for-integration-test";
        var view = models.update(embedding, "https://provider.example/v1/embeddings", "custom", secret, 1, 5,
                "default", false, () -> {});
        assertThat(view.keyConfigured()).isTrue();
        assertThat(view.url()).isEqualTo("https://provider.example/v1");
        assertThat(mapper.writeValueAsString(view)).doesNotContain(secret);
        assertThat(new String(Files.readAllBytes(dir.resolve("embedding.enc")), java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain(secret);
        var reloaded = load();
        assertThat(reloaded.view(embedding)).isEqualTo(view);
        assertThat(reloaded.view(llm)).isEqualTo(models.view(llm));
        assertThat(reloaded.generation("old")).isNotEqualTo("old").isEqualTo(models.generation("old"));
        var updated = reloaded.update(embedding, view.url(), view.model(), "", 2, 15, view.revision(), false, () -> {});
        assertThat(updated.keyConfigured()).isTrue();
        assertThat(reloaded.generation("old")).isEqualTo(models.generation("old"));
        assertThatThrownBy(() -> reloaded.update(embedding, view.url(), view.model(), "", 2, 15,
                view.revision(), false, () -> {})).isInstanceOf(DomainBadRequestException.class);
        reloaded.update(embedding, null, null, null, 0, 0, updated.revision(), true, () -> {});
        assertThat(load().generation("old")).isEqualTo("old");
    }

    @Test
    void preventsSecretForwardingAndIsolatesPermitPools() throws Exception {
        var models = load();
        assertThatThrownBy(() -> models.update(llm, "https://alternate.example/v1", "llm", null, 1, 4,
                "default", false, () -> {})).isInstanceOf(DomainBadRequestException.class);
        for (var url : java.util.List.of("https://127.0.0.1:9000", "https://[::1]/v1", "http://127.0.0.1:9000", "https://a:b@api.example/v1", "https://api.example/?key=secret")) {
            assertThatThrownBy(() -> models.update(llm, url, "llm", "fake", 1, 4,
                    "default", false, () -> {})).isInstanceOf(DomainBadRequestException.class);
        }
        models.update(llm, "https://provider.example/v1", "llm", "fake", 1, 4, "default", false, () -> {});
        models.llm().invoke(() -> {
            assertThatThrownBy(() -> models.llm().invoke(() -> 1)).isInstanceOf(DiscoveryUnavailableException.class);
            assertThat(models.embedding().invoke(() -> 2)).isEqualTo(2);
            return 0;
        });
        assertThat(models.llm().invoke(() -> 1)).isEqualTo(1);
    }
}
