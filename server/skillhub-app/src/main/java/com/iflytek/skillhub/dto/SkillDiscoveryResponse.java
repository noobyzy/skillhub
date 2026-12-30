package com.iflytek.skillhub.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties = "items")
public record SkillDiscoveryResponse(List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "Present while candidates remain, even when the current page is empty") String nextCursor,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> steps,
        @JsonInclude(JsonInclude.Include.NON_NULL) Recommendation recommendation) {
    public SkillDiscoveryResponse(List<Item> items, String nextCursor) { this(items, nextCursor, List.of(), null); }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "DiscoveryMetadata", requiredProperties = {"name", "description"})
    public record Metadata(@Schema(nullable = true) String name, @Schema(nullable = true) String description) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "DiscoveryDownload", requiredProperties = {"type", "url", "obsUri"})
    public record Download(@Schema(allowableValues = "api") String type,
                           @Schema(nullable = true, description = "Pinned HTTPS download with SkillHub authentication") String url,
                           @Schema(nullable = true, description = "Existing OBS package, separate storage authorization required") String obsUri) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "DiscoveryEvaluation", requiredProperties = {"ootb", "os", "supportedOs", "capabilities", "domain", "orientation", "quality"})
    public record Evaluation(@Schema(nullable = true, allowableValues = {"yes", "no"}) String ootb,
                             @Schema(nullable = true, allowableValues = {"universal", "nonUniversal"}) String os,
                             @ArraySchema(arraySchema = @Schema(description = "Complete version list in canonical order, empty for missing or invalid data"),
                                     schema = @Schema(allowableValues = {"win", "linux", "macos", "Android", "ios", "HarmonyOS"}))
                             List<String> supportedOs, List<String> capabilities, @Schema(nullable = true) String domain,
                             @Schema(nullable = true) String orientation, Quality quality) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "DiscoveryQuality", requiredProperties = {"safety", "completeness", "actionability", "maintainability", "cost_awareness"})
    public record Quality(@Schema(nullable = true) String safety, @Schema(nullable = true) String completeness,
                          @Schema(nullable = true) String actionability, @Schema(nullable = true) String maintainability,
                          @Schema(nullable = true) String cost_awareness) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "SkillDiscoveryItem", requiredProperties = {"namespace", "slug", "latestVersion", "displayName",
            "summary", "source", "rank", "matchType", "fitReason", "metadata", "labels", "evaluation", "download"})
    public record Item(String namespace, String slug, String latestVersion, String displayName,
                       String summary, String source, int rank,
                       @Schema(allowableValues = {"exact", "lexical", "semantic", "hybrid"}) String matchType,
                       String fitReason, Metadata metadata, List<SkillLabelDto> labels, Evaluation evaluation,
                       Download download, @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Integer> stepIds,
                       @JsonInclude(JsonInclude.Include.NON_EMPTY) List<StepMatch> stepMatches) {}

    @Schema(name = "SkillDiscoveryStepMatch", requiredProperties = {"stepId", "score", "specialist", "fitReason"})
    public record StepMatch(int stepId, @Schema(minimum = "1", maximum = "100") int score,
                            boolean specialist, String fitReason) {}

    @Schema(name = "SkillDiscoveryRecommendation", requiredProperties = {"primary", "minimum"},
            description = "One entry per step. Values are 1-based positions in all items loaded through this page, or 0 for an unmatched step.")
    public record Recommendation(List<Integer> primary, List<Integer> minimum) {}
}
