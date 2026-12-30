package com.iflytek.skillhub.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.skill.SkillVersion;
import com.iflytek.skillhub.domain.skill.SkillVersionRepository;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse.Download;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse.Evaluation;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse.Metadata;
import com.iflytek.skillhub.dto.SkillDiscoveryResponse.Quality;
import com.iflytek.skillhub.dto.SkillLabelDto;
import com.iflytek.skillhub.search.SkillCardFilters;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.Hit;
import com.iflytek.skillhub.storage.ObjectStorageService;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Batch projection of the versions returned by recall. Never project a replacement latest version. */
@Service
public class DiscoveryDetails {
    record Detail(Metadata metadata, List<SkillLabelDto> labels, Evaluation evaluation, Download download) {}

    private final SkillVersionRepository versions;
    private final SkillLabelProjectionService labels;
    private final SkillWebUrls urls;
    private final ObjectStorageService storage;
    private final ObjectMapper mapper;

    public DiscoveryDetails(SkillVersionRepository versions, SkillLabelProjectionService labels, SkillWebUrls urls,
                            ObjectStorageService storage, ObjectMapper mapper) {
        this.versions = versions;
        this.labels = labels;
        this.urls = urls;
        this.storage = storage;
        this.mapper = mapper;
    }

    Map<Long, Detail> load(List<Hit> hits) {
        if (hits.isEmpty()) return Map.of();
        var pinned = versions.findByIdIn(hits.stream().map(Hit::versionId).toList()).stream()
                .collect(Collectors.toMap(SkillVersion::getId, Function.identity()));
        var result = new HashMap<Long, Detail>();
        // At most one page (20 objects). Do not hold database connections while waiting on OBS.
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var locations = new HashMap<Long, CompletableFuture<String>>();
            pinned.forEach((id, version) -> {
                String key = version.bundleStorageKey();
                locations.put(id, CompletableFuture.supplyAsync(() -> storage.persistedBundleUri(key).orElse(null), executor));
            });
            var categories = labels.labelsBySkillIds(pinned.values().stream().map(SkillVersion::getSkillId).toList());
            for (Hit hit : hits) {
                var version = pinned.get(hit.versionId());
                if (version == null || !hit.version().equals(version.getVersion())) continue;
                var metadata = read(version.getParsedMetadataJson());
                String url = urls.versionDownload(hit.namespace(), hit.slug(), hit.version(), version.getSkillId());
                result.put(hit.versionId(), new Detail(declared(metadata),
                        categories.getOrDefault(version.getSkillId(), List.of()), evaluation(metadata.path("skillCard")),
                        new Download("api", url, locations.get(hit.versionId()).join())));
            }
        }
        return result;
    }

    private JsonNode read(String value) {
        if (value == null || value.isBlank()) return mapper.createObjectNode();
        try {
            return mapper.readTree(value);
        } catch (JsonProcessingException invalid) {
            return mapper.createObjectNode();
        }
    }

    static Metadata declared(JsonNode metadata) {
        // Imported packages may use a collision-free registry name. Keep the original declaration.
        var frontmatter = metadata.path("frontmatter");
        return new Metadata(text(frontmatter, metadata, "name"), text(frontmatter, metadata, "description"));
    }

    private static String text(JsonNode frontmatter, JsonNode metadata, String key) {
        String value = frontmatter.path(key).textValue();
        return value == null ? metadata.path(key).textValue() : value;
    }

    static Evaluation evaluation(JsonNode card) {
        var capability = card.path("capability");
        var methodology = capability.path("methodology");
        var quality = card.path("quality");
        var names = new LinkedHashSet<String>();
        var specialties = capability.path("special_capability");
        if (specialties.isArray()) {
            for (var name : specialties) if (name.isTextual() && !name.textValue().isBlank()) names.add(name.textValue());
        }
        var supported = supportedSystems(card.at("/platform/os"));
        String coverage = supported.isEmpty() ? null
                : supported.size() == SkillCardFilters.SYSTEMS.size() ? "universal" : "nonUniversal";
        return new Evaluation(known(card.at("/dependency/is_ootb"), List.of("yes", "no")),
                coverage, supported, List.copyOf(names),
                known(methodology.at("/domain_specificity/score"), SkillCardFilters.DOMAINS),
                known(methodology.at("/procedural_orientation/score"), SkillCardFilters.ORIENTATIONS),
                new Quality(grade(quality, "safety"), grade(quality, "completeness"), grade(quality, "actionability"),
                        grade(quality, "maintainability"), grade(quality, "cost_awareness")));
    }

    private static String grade(JsonNode quality, String dimension) {
        return known(quality.path(dimension).path("level"), SkillCardFilters.GRADES);
    }

    private static String known(JsonNode node, List<String> values) {
        return node.isTextual() && values.contains(node.textValue()) ? node.textValue() : null;
    }

    private static List<String> supportedSystems(JsonNode systems) {
        if (!systems.isArray() || systems.isEmpty()) return List.of();
        var unique = new LinkedHashSet<String>();
        for (var system : systems) {
            if (known(system, SkillCardFilters.SYSTEMS) == null) return List.of();
            unique.add(system.textValue());
        }
        return SkillCardFilters.SYSTEMS.stream().filter(unique::contains).toList();
    }
}
