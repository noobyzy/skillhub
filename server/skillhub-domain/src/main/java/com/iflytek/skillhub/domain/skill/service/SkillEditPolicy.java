package com.iflytek.skillhub.domain.skill.service;

import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.shared.exception.DomainForbiddenException;
import com.iflytek.skillhub.domain.skill.*;

import java.math.BigInteger;
import java.util.Set;
import java.util.regex.Pattern;

public final class SkillEditPolicy {
    private static final Pattern PORTABLE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}");
    private static final Pattern NUMERIC = Pattern.compile("[vV]?[0-9]+(?:\\.[0-9]+)*");

    private SkillEditPolicy() {}

    public static void requireAdmin(Set<String> roles, NamespaceRole scope, boolean readable) {
        if (!readable || !(roles.contains("SUPER_ADMIN") || scope == NamespaceRole.ADMIN
                || scope == NamespaceRole.OWNER || (scope != null && roles.contains("SKILL_ADMIN")))) {
            throw new DomainForbiddenException("error.auth.forbidden");
        }
    }

    public static void checkBase(Skill skill, SkillVersion source) {
        if (skill.isHidden() || skill.isGithubSyncManaged() || skill.getStatus() != SkillStatus.ACTIVE
                || !skill.getId().equals(source.getSkillId()) || !source.getId().equals(skill.getLatestVersionId())
                || source.getStatus() != SkillVersionStatus.PUBLISHED || !source.isBundleReady()
                || !source.isDownloadReady() || source.getGithubSyncIngestionId() != null) {
            throw new DomainBadRequestException("error.skill.editor.stale");
        }
    }

    /** Registry versions include labels such as 4.x. Compare ordered numeric versions only. */
    public static void requireNewVersion(String current, String next) {
        if (next == null || !PORTABLE.matcher(next).matches() || next.equalsIgnoreCase(current)) {
            throw new DomainBadRequestException("error.skill.editor.version");
        }
        if (!NUMERIC.matcher(current).matches() || !NUMERIC.matcher(next).matches()) return;
        String[] before = current.replaceFirst("^[vV]", "").split("\\.");
        String[] after = next.replaceFirst("^[vV]", "").split("\\.");
        for (int i = 0; i < Math.max(before.length, after.length); i++) {
            int cmp = new BigInteger(i < after.length ? after[i] : "0")
                    .compareTo(new BigInteger(i < before.length ? before[i] : "0"));
            if (cmp > 0) return;
            if (cmp < 0) break;
        }
        throw new DomainBadRequestException("error.skill.editor.version");
    }
}
