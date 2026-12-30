package com.iflytek.skillhub.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.databind.JsonNode;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.IllformedLocaleException;
import java.util.Locale;

public record SkillDiscoveryRequest(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 1, maxLength = 1000) String task,
        @Schema(minimum = "1", maximum = "20", defaultValue = "8") int limit,
        String locale, String namespace,
        @Schema(allowableValues = {"all", "platform", "github"}, defaultValue = "all") String source,
        @Schema(minimum = "10", maximum = "500", defaultValue = "100") int topK,
        @Schema(maxLength = 68, description = "Continuation from the previous page for the same task and filters") String cursor,
        @Schema(allowableValues = {"direct", "auto", "manual"},
                description = "Manual tasks contain 2 to 8 nonblank lines") String mode, SkillSearchFilters filters) {

    public SkillDiscoveryRequest(String task, int limit, String locale, String namespace, String source, int topK, String cursor) {
        this(task, limit, locale, namespace, source, topK, cursor, "direct", SkillSearchFilters.EMPTY);
    }

    // Validate JSON types before Jackson can coerce a decimal or a quoted number to an integer.
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static SkillDiscoveryRequest parse(JsonNode body) {
        SkillSearchFilters.checkKeys(body, "", java.util.List.of(
                "task", "mode", "namespace", "locale", "limit", "topK", "source", "cursor", "filters"));
        String task = text(body, "task");
        if (task == null || (task = task.strip()).isEmpty() || task.codePointCount(0, task.length()) > 1000) {
            throw SkillSearchFilters.invalid("task");
        }
        String mode = text(body, "mode");
        if (mode == null) mode = "direct";
        if (!java.util.Set.of("direct", "auto", "manual").contains(mode)) throw SkillSearchFilters.invalid("mode");
        if (mode.equals("manual")) {
            long lines = task.lines().filter(line -> !line.isBlank()).count();
            if (lines < 2 || lines > 8) throw SkillSearchFilters.invalid("task");
        }
        int size = integer(body, "limit", 1, 20, 8);
        int topK = integer(body, "topK", SkillDiscoveryQueryService.MIN_TOP_K,
                SkillDiscoveryQueryService.MAX_TOP_K, SkillDiscoveryQueryService.DEFAULT_TOP_K);
        String cursor = text(body, "cursor");
        if (cursor != null && (cursor.isBlank() || cursor.length() > 68)) throw SkillSearchFilters.invalid("cursor");
        String locale = text(body, "locale");
        if (locale != null) {
            try {
                new Locale.Builder().setLanguageTag(locale);
            } catch (IllformedLocaleException ignored) {
                throw SkillSearchFilters.invalid("locale");
            }
        }
        String source = text(body, "source");
        if (source != null && !java.util.Set.of("all", "platform", "github").contains(source)) {
            throw SkillSearchFilters.invalid("source");
        }
        return new SkillDiscoveryRequest(task, size, locale, text(body, "namespace"),
                source == null ? "all" : source, topK, cursor, mode, SkillSearchFilters.parse(body.get("filters")));
    }

    private static int integer(JsonNode body, String field, int minimum, int maximum, int fallback) {
        JsonNode value = body.get(field);
        if (value == null) return fallback;
        if (!value.isIntegralNumber() || !value.canConvertToInt()) throw SkillSearchFilters.invalid(field);
        int number = value.intValue();
        if (number < minimum || number > maximum) throw SkillSearchFilters.invalid(field);
        return number;
    }

    private static String text(JsonNode body, String field) {
        JsonNode value = body.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw SkillSearchFilters.invalid(field);
        return value.textValue();
    }
}
