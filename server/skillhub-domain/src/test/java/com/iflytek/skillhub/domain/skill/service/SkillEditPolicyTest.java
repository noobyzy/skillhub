package com.iflytek.skillhub.domain.skill.service;

import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.shared.exception.DomainForbiddenException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SkillEditPolicyTest {
    @Test void scopeAndReadAccessAreRequired() {
        SkillEditPolicy.requireAdmin(Set.of("SUPER_ADMIN"), null, true);
        SkillEditPolicy.requireAdmin(Set.of("SKILL_ADMIN"), NamespaceRole.MEMBER, true);
        SkillEditPolicy.requireAdmin(Set.of(), NamespaceRole.ADMIN, true);
        SkillEditPolicy.requireAdmin(Set.of(), NamespaceRole.OWNER, true);
        assertThrows(DomainForbiddenException.class,
                () -> SkillEditPolicy.requireAdmin(Set.of("SKILL_ADMIN"), null, true));
        assertThrows(DomainForbiddenException.class,
                () -> SkillEditPolicy.requireAdmin(Set.of("USER_ADMIN"), NamespaceRole.MEMBER, true));
        assertThrows(DomainForbiddenException.class,
                () -> SkillEditPolicy.requireAdmin(Set.of("SKILL_ADMIN"), NamespaceRole.MEMBER, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1.2", "1.2.0.0", "1.1.99", "", "1.2/new", "例", " 2.0"})
    void rejectsInvalidOrOldVersions(String next) {
        assertThrows(DomainBadRequestException.class, () -> SkillEditPolicy.requireNewVersion("1.2.0", next));
    }

    @Test void supportsRegistryVersions() {
        SkillEditPolicy.requireNewVersion("1.2", "1.10");
        SkillEditPolicy.requireNewVersion("4.x", "4.1.0");
        SkillEditPolicy.requireNewVersion("0.0.1", "0.0.2-rc1");
    }
}
