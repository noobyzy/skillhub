package com.iflytek.skillhub.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.search.SkillCardFilters;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static com.iflytek.skillhub.search.SkillCardFilters.*;

@Schema(description = "Match any category or specialty, AND all remaining dimensions. Omit unconstrained fields.",
        additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record SkillSearchFilters(
        @ArraySchema(minItems = 1, schema = @Schema(description = "Visible label slug")) List<String> labels,
        @ArraySchema(minItems = 1, schema = @Schema(description = "Exact capability dictionary name")) List<String> capabilities,
        @Schema(allowableValues = {"yes", "no"}) String ootb,
        List<String> os,
        @ArraySchema(minItems = 1, arraySchema = @Schema(
                description = "Only when os includes nonUniversal. Require ALL selected systems on that branch. HTTP 400 for null, empty, unknown or all six. Duplicates are ignored.",
                example = "[\"win\",\"linux\"]"),
                schema = @Schema(allowableValues = {"win", "linux", "macos", "Android", "ios", "HarmonyOS"}))
        List<String> supportedOs,
        @ArraySchema(minItems = 1, schema = @Schema(allowableValues = {"高度通用", "偏通用", "均衡", "偏专业", "高度专业"}))
        List<String> domain,
        @ArraySchema(minItems = 1, schema = @Schema(allowableValues = {"方法主导", "偏方法", "均衡", "偏知识", "知识主导"}))
        List<String> orientation,
        Quality quality) {

    @Schema(name = "DiscoveryQualityFilter", additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record Quality(Rule safety, Rule completeness, Rule actionability, Rule maintainability, Rule cost_awareness) {}

    @Schema(name = "DiscoveryGradeRule", description = "Exactly one of min (inclusive lower bound) or in (accepted grades)",
            minProperties = 1, maxProperties = 1, additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
    public record Rule(@Schema(allowableValues = {"Poor", "Average", "Good"}) String min,
                       @ArraySchema(minItems = 1, schema = @Schema(allowableValues = {"Poor", "Average", "Good"}))
                       List<String> in) {
        List<String> accepted() {
            return min == null ? GRADES.stream().filter(in::contains).toList()
                    : GRADES.subList(GRADES.indexOf(min), GRADES.size());
        }
    }

    public static final SkillSearchFilters EMPTY =
            new SkillSearchFilters(List.of(), List.of(), null, List.of(), List.of(), List.of(), List.of(), null);

    public SkillCardFilters cardFilters() {
        Map<String, List<String>> grades = new LinkedHashMap<>();
        if (quality != null) {
            Rule[] rules = {quality.safety(), quality.completeness(), quality.actionability(),
                    quality.maintainability(), quality.cost_awareness()};
            for (int i = 0; i < rules.length; i++) {
                if (rules[i] != null) grades.put(DIMENSIONS.get(i), rules[i].accepted());
            }
        }
        return new SkillCardFilters(ootb, os, supportedOs, capabilities, domain, orientation, grades);
    }

    public static SkillSearchFilters parse(JsonNode node) {
        if (node == null) return EMPTY;
        checkKeys(node, "filters", List.of("labels", "capabilities", "ootb", "os", "supportedOs", "domain", "orientation", "quality"));
        JsonNode q = node.get("quality");
        Quality quality = null;
        if (q != null) {
            checkKeys(q, "filters.quality", DIMENSIONS);
            quality = new Quality(rule(q, "safety"), rule(q, "completeness"), rule(q, "actionability"),
                    rule(q, "maintainability"), rule(q, "cost_awareness"));
        }
        List<String> os = coverage(node.get("os"));
        return new SkillSearchFilters(
                values(node.get("labels"), "filters.labels", null),
                values(node.get("capabilities"), "filters.capabilities", null),
                choice(node.get("ootb"), "filters.ootb", List.of("yes", "no")),
                os, supportedSystems(node.get("supportedOs"), os),
                values(node.get("domain"), "filters.domain", DOMAINS),
                values(node.get("orientation"), "filters.orientation", ORIENTATIONS), quality);
    }

    private static List<String> coverage(JsonNode node) {
        if (node == null) return List.of();
        if (node.isTextual()) return List.of(choice(node, "filters.os", COVERAGES));
        var selected = values(node, "filters.os", COVERAGES);
        return COVERAGES.stream().filter(selected::contains).toList();
    }

    private static List<String> supportedSystems(JsonNode node, List<String> os) {
        if (node == null) return List.of();
        if (!os.contains("nonUniversal")) throw new DomainBadRequestException("error.discovery.systems.branch");
        if (!node.isArray() || node.isEmpty()) throw new DomainBadRequestException("error.discovery.systems.array");
        var selected = new java.util.HashSet<String>();
        for (var value : node) {
            if (!value.isTextual() || !SYSTEMS.contains(value.textValue())) {
                throw new DomainBadRequestException("error.discovery.systems.unknown");
            }
            selected.add(value.textValue());
        }
        if (selected.size() == SYSTEMS.size()) throw new DomainBadRequestException("error.discovery.systems.all");
        return SYSTEMS.stream().filter(selected::contains).toList();
    }

    private static Rule rule(JsonNode quality, String name) {
        if (!quality.has(name)) return null;
        JsonNode node = quality.get(name);
        String path = "filters.quality." + name;
        checkKeys(node, path, List.of("min", "in"));
        if (node.size() != 1) throw invalid(path);
        return new Rule(choice(node.get("min"), path + ".min", GRADES),
                values(node.get("in"), path + ".in", GRADES));
    }

    static void checkKeys(JsonNode node, String path, List<String> allowed) {
        if (!node.isObject()) throw invalid(path);
        for (var key : node.properties()) {
            String field = key.getKey();
            if (!allowed.contains(field)) throw invalid(field.matches("[\\p{L}0-9_-]{1,64}")
                    ? (path.isEmpty() ? field : path + "." + field) : path);
        }
    }

    private static String choice(JsonNode node, String path, List<String> allowed) {
        if (node == null) return null;
        if (!node.isTextual() || node.textValue().isBlank() || (allowed != null && !allowed.contains(node.textValue()))) {
            throw invalid(path);
        }
        return node.textValue();
    }

    private static List<String> values(JsonNode node, String path, List<String> allowed) {
        if (node == null) return List.of();
        if (!node.isArray() || node.isEmpty()) throw invalid(path);
        var values = new TreeSet<String>();
        for (JsonNode item : node) values.add(choice(item, path, allowed));
        return List.copyOf(values);
    }

    public static DomainBadRequestException invalid(String path) {
        return new DomainBadRequestException("error.discovery.field.invalid", path.isEmpty() ? "request" : path);
    }
}
