package com.iflytek.skillhub.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record SkillLifecycleVersionResponse(
        Long id,
        String version,
        String status,
        String displayName,
        String summary,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer syncRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) String isOotb,
        @JsonInclude(JsonInclude.Include.NON_NULL) String configuredAt
) {
    public SkillLifecycleVersionResponse(Long id, String version, String status, String displayName,
                                         String summary, Integer syncRevision) {
        this(id, version, status, displayName, summary, syncRevision, null, null);
    }
    public SkillLifecycleVersionResponse(Long id, String version, String status, String displayName,
                                         String summary, Integer syncRevision, String isOotb) {
        this(id, version, status, displayName, summary, syncRevision, isOotb, null);
    }
    public SkillLifecycleVersionResponse(Long id, String version, String status) {
        this(id, version, status, null, null, null);
    }
}
