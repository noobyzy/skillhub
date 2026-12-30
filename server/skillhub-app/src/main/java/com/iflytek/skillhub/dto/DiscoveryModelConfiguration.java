package com.iflytek.skillhub.dto;

import com.iflytek.skillhub.search.postgres.DiscoveryModelSettings;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(requiredProperties = {"embedding", "llm", "indexReady"})
public record DiscoveryModelConfiguration(Provider embedding, Provider llm,
                                          boolean indexReady) {
    @Schema(name = "DiscoveryModelView", requiredProperties = {"url", "model", "maxConcurrency", "timeoutSeconds", "keyConfigured", "revision", "overridden"})
    public record Provider(String url, String model, int maxConcurrency, int timeoutSeconds, boolean keyConfigured,
                           String revision, boolean overridden) {
        public Provider(DiscoveryModelSettings.View v) {
            this(v.url(), v.model(), v.maxConcurrency(), v.timeoutSeconds(), v.keyConfigured(), v.revision(), v.overridden());
        }
    }

    @Schema(name = "DiscoveryModelUpdate", requiredProperties = {"revision"})
    public record Update(String url, String model, @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String key,
                         @Schema(minimum = "1", maximum = "64") int maxConcurrency,
                         @Schema(minimum = "1", maximum = "120") int timeoutSeconds,
                         String revision, boolean reset) {
        @Override public String toString() { return "[discovery configuration update]"; }
    }
}
