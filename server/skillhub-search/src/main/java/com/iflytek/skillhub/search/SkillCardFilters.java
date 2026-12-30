package com.iflytek.skillhub.search;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Canonical hard constraints. An empty set means the corresponding dimension is unconstrained. */
public record SkillCardFilters(String ootb, List<String> os, List<String> supportedOs, List<String> capabilities, List<String> domain,
                               List<String> orientation, Map<String, List<String>> quality) {
    public static final SkillCardFilters NONE = new SkillCardFilters(null, List.of(), List.of(), List.of(), List.of(), List.of(), Map.of());
    public static final List<String> COVERAGES = List.of("universal", "nonUniversal");
    public static final List<String> SYSTEMS = List.of("win", "linux", "macos", "Android", "ios", "HarmonyOS");
    public static final List<String> DOMAINS = List.of("高度通用", "偏通用", "均衡", "偏专业", "高度专业");
    public static final List<String> ORIENTATIONS = List.of("方法主导", "偏方法", "均衡", "偏知识", "知识主导");
    public static final List<String> GRADES = List.of("Poor", "Average", "Good");
    public static final List<String> DIMENSIONS = List.of("safety", "completeness", "actionability",
            "maintainability", "cost_awareness");

    public SkillCardFilters {
        os = List.copyOf(os);
        supportedOs = List.copyOf(supportedOs);
        capabilities = List.copyOf(capabilities);
        domain = List.copyOf(domain);
        orientation = List.copyOf(orientation);
        var normalized = new TreeMap<String, List<String>>();
        quality.forEach((name, grades) -> {
            if (!DIMENSIONS.contains(name)) throw new IllegalArgumentException("Unknown quality dimension");
            normalized.put(name, List.copyOf(grades));
        });
        quality = Collections.unmodifiableMap(normalized);
    }
}
