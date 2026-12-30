package com.iflytek.skillhub.search;

import java.util.List;
import java.util.function.Consumer;

/** Retrieves only currently installable, version-pinned marketplace entries. */
public interface SkillDiscoveryQueryService {
    int DEFAULT_TOP_K = 100;
    int MIN_TOP_K = 10;
    int MAX_TOP_K = 500;

    record StepMatch(int stepId, int score, boolean specialist, String evidence) {}

    record Hit(String namespace, String slug, String version, String displayName, String summary,
               String source, String matchType, String evidence, List<StepMatch> stepMatches) {
        public Hit(String namespace, String slug, String version, String displayName, String summary,
                   String source, String matchType, String evidence) {
            this(namespace, slug, version, displayName, summary, source, matchType, evidence, List.of());
        }
    }

    record Page(List<Hit> hits, String nextCursor, List<String> steps) {
        public Page(List<Hit> hits, String nextCursor) { this(hits, nextCursor, List.of()); }
    }

    enum Stage { PLANNING, RETRIEVING, SELECTING, ASSEMBLING }
    record Progress(Stage stage, List<String> steps) {}

    default Page discoverPlan(SearchQuery query, int topK, String cursor, boolean auto, Consumer<Progress> progress) {
        throw new com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException("error.discovery.request.invalid");
    }

    Page discover(SearchQuery query, int topK, String cursor);
}
