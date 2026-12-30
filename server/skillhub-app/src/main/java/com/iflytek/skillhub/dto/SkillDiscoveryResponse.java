package com.iflytek.skillhub.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties = "items")
public record SkillDiscoveryResponse(List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Present while candidates remain, even when the current page is empty") String nextCursor,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> steps,
        @JsonInclude(JsonInclude.Include.NON_NULL) Recommendation recommendation) {
    public SkillDiscoveryResponse(List<Item> items, String nextCursor) { this(items, nextCursor, List.of(), null); }
    @Schema(name = "SkillDiscoveryItem", requiredProperties = {"namespace", "slug", "latestVersion", "displayName",
            "summary", "source", "rank", "matchType", "fitReason"})
    public record Item(String namespace, String slug, String latestVersion, String displayName,
                       String summary, String source, int rank,
                       @Schema(allowableValues = {"exact", "lexical", "semantic", "hybrid"}) String matchType,
                       String fitReason, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Integer> stepIds,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<StepMatch> stepMatches) {}

    @Schema(name = "SkillDiscoveryStepMatch", requiredProperties = {"stepId", "score", "specialist", "fitReason"})
    public record StepMatch(int stepId, @Schema(minimum = "1", maximum = "100") int score,
                            boolean specialist, String fitReason) {}

    @Schema(name = "SkillDiscoveryRecommendation", requiredProperties = {"primary", "minimum"},
            description = "One entry per step. Values are 1-based positions in all items loaded through this page, or 0 for an unmatched step.")
    public record Recommendation(List<Integer> primary, List<Integer> minimum) {}
}
