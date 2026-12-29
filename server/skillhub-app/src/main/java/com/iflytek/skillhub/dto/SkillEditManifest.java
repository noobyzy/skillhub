package com.iflytek.skillhub.dto;

import java.util.List;

public record SkillEditManifest(String version, List<SkillEditFileInfo> files, boolean requiresSetup, boolean configured) {
    public record SkillEditFileInfo(String path, long size) {}
}
