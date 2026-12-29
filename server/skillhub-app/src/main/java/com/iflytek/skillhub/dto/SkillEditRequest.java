package com.iflytek.skillhub.dto;

import java.util.List;

/** File contents are base64, including empty files. Only changed files travel back. */
public record SkillEditRequest(String version, List<SkillEditWrite> writes, List<String> deletes,
                               boolean configured, boolean confirmWarnings, boolean confirmDistribution) {
    public record SkillEditWrite(String path, String base64) {
        @Override public String toString() { return "Write[redacted]"; }
    }
}
