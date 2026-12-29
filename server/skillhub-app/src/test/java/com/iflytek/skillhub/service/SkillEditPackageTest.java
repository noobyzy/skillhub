package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.SkillFile;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import com.iflytek.skillhub.dto.SkillEditRequest;
import com.iflytek.skillhub.dto.SkillEditRequest.SkillEditWrite;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.jupiter.api.Assertions.*;

class SkillEditPackageTest {
    private final ObjectMapper json = new ObjectMapper();
    private static final String HEADER = "---\r\nname: Sample\r\ndescription: Demo\r\nmetadata:\r\n  version: 1.0\r\n---\r\n";
    private static final String TEXT = HEADER + "version: keep body\r\n";

    @Test void preservesDocumentAndUpdatesBothVersionLocations() throws Exception {
        var previous = json.readTree("{\"frontmatter\":{\"name\":\"Sample\"}}");
        String edited = SkillEditPackage.updateHeader(TEXT, "1.1", "sample", previous, json);
        assertTrue(edited.contains("  version: \"1.1\"\r\nversion: \"1.1\"\r\n---\r\n"));
        assertTrue(edited.endsWith("version: keep body\r\n"));
        assertEquals(edited, SkillEditPackage.updateHeader(edited, "1.1", "sample", previous, json));
        assertThrows(DomainBadRequestException.class,
                () -> SkillEditPackage.updateHeader("missing header", "1.1", "sample", previous, json));
    }

    @Test void editsLegacyImportWithArchiveVerificationAndBinaryPreservation() throws Exception {
        try (var pack = new SkillEditPackage()) {
            Map<String,byte[]> files = Map.of("SKILL.md", "Legacy".getBytes(StandardCharsets.UTF_8),
                    "_meta.json", "{\"latest\":{\"version\":\"1.0\"},\"key\":true}".getBytes(StandardCharsets.UTF_8),
                    "file.bin", new byte[]{0,42,-1}, "delete.txt", new byte[0]);
            var manifest = new ArrayList<SkillFile>();
            var stream = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(stream)) {
                for (var e : files.entrySet()) {
                    zip.putNextEntry(new ZipEntry(e.getKey()));
                    zip.write(e.getValue());
                    zip.closeEntry();
                    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(e.getValue()));
                    manifest.add(new SkillFile(1L, e.getKey(), (long)e.getValue().length, "text/plain", sha, ""));
                }
            }
            assertThrows(DomainBadRequestException.class,
                    () -> SkillEditPackage.verify(manifest.getFirst(), new byte[]{42}));
            pack.load(new ByteArrayInputStream(stream.toByteArray()), manifest);
            for (String bad : List.of("../test", "/tmp/a", "a\\b", "file/../sample")) {
                assertThrows(DomainBadRequestException.class, () -> pack.apply(new SkillEditRequest("1.1",
                        List.of(new SkillEditWrite(bad, "")), List.of(), false, false, true)));
            }
            assertThrows(DomainBadRequestException.class, () -> pack.apply(new SkillEditRequest("1.1",
                    List.of(), List.of("SKILL.md"), false, false, true)));
            pack.apply(new SkillEditRequest("1.1", List.of(new SkillEditWrite("new.txt", "YWJj")),
                    List.of("delete.txt"), false, false, true));
            var meta = pack.synchronize("1.1", "record", json.readTree("{}"), json, new SkillMetadataParser());
            assertEquals("record", meta.name());
            assertEquals("1.1", meta.version());
            Map<String,byte[]> updated = new HashMap<>();
            pack.entries().forEach(entry -> updated.put(entry.path(), entry.content()));
            assertArrayEquals(files.get("file.bin"), updated.get("file.bin"));
            assertFalse(updated.containsKey("delete.txt"));
            assertEquals("abc", new String(updated.get("new.txt"), StandardCharsets.UTF_8));
            assertEquals("1.1", json.readTree(updated.get("_meta.json")).at("/latest/version").asText());
            assertTrue(json.readTree(updated.get("_meta.json")).path("key").asBoolean());
        }
    }
}
