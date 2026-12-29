package com.iflytek.skillhub.domain.skill;

import com.iflytek.skillhub.domain.skill.metadata.SkillMetadata;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class SkillVersionStorageTest {
    private static void setField(SkillVersion version, String name, Object value) {
        try {
            var field = SkillVersion.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(version, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private SkillVersion version(long id) {
        SkillVersion v = new SkillVersion(12L, "1.2.0+build.3", "owner");
        setField(v, "id", id);
        return v;
    }

    @Test
    void declaredNameSurvivesImportAndVersionReplacement() {
        SkillMetadata metadata = new SkillMetadata("provider-pdf", "text", "1.2.0+build.3", "",
                Map.of("name", "PDF Reader"), "Display override");
        SkillVersion original = version(47);
        SkillVersion replacement = version(49);
        for (SkillVersion v : new SkillVersion[]{original, replacement}) {
            v.assignStorageDirectory("team", metadata.name(), metadata.declaredName());
        }
        assertEquals("skills/team/47/1.2.0+build.3/PDF Reader/", original.fileStoragePrefix());
        assertEquals("packages/team/47/1.2.0+build.3/PDF Reader/bundle.zip", original.bundleStorageKey());
        assertNotEquals(original.fileStoragePrefix(), replacement.fileStoragePrefix());
        assertNotEquals(original.bundleStorageKey(), replacement.bundleStorageKey());
        assertThrows(IllegalStateException.class, () -> original.assignStorageDirectory("other", "x", "x"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"..", ".", "../dir", "Excel / XLSX", "a\\b", "a\nb", "x%2Fy", "a?b", "a#b"})
    void fallbackCannotCreateAnExtraLevel(String name) {
        SkillVersion v = version(47);
        v.assignStorageDirectory("team", "demo", name);
        assertEquals("skills/team/47/1.2.0+build.3/demo/", v.fileStoragePrefix());
    }

    @Test
    void existingDirectoriesAreNotRecomputed() {
        SkillVersion v = version(47);
        assertEquals("skills/12/47/", v.fileStoragePrefix());
        String previous = "team/demo-12/1.2.0-47";
        setField(v, "storageDirectory", previous);
        assertEquals("skills/" + previous + "/", v.fileStoragePrefix());
        assertEquals("packages/" + previous + "/bundle.zip", v.bundleStorageKey());
    }
}
