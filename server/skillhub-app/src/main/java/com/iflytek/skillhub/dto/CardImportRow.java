package com.iflytek.skillhub.dto;

import java.util.List;

public record CardImportRow(int index, String source, String slug, String version, String versionSource,
                            boolean versionConflict, int fileCount, long bytes, String action,
                            List<String> warnings, Long versionId) {}
