package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.SkillFile;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadata;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import com.iflytek.skillhub.domain.skill.validation.PackageEntry;
import com.iflytek.skillhub.domain.skill.validation.SkillPackagePolicy;
import com.iflytek.skillhub.dto.SkillEditRequest;
import org.springframework.util.FileSystemUtils;

import java.io.*;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** Rebuild only from server-recorded entries. Never use a package path as a local filename. */
final class SkillEditPackage implements AutoCloseable {
    private static final String DOCUMENT = "SKILL.md";
    private static final int MAX_CHANGE_BYTES = 32 * 1024 * 1024;
    private static final Pattern HEADER = Pattern.compile("(?ms)\\A\\s*?---[ \\t]*(\\r?\\n)(.*?)^---[ \\t]*\\r?$");
    private static final Pattern ROOT_VERSION = Pattern.compile("(?m)^([\"']?version[\"']?[ \\t]*:[ \\t]*)[^\\r\\n]*");
    private static final Pattern NESTED_VERSION = Pattern.compile(
            "(?m)^metadata:[ \\t]*\\r?\\n(?:[ \\t]+[^\\r\\n]*\\r?\\n)*?([ \\t]+version:[ \\t]*)[^\\r\\n]*");
    private final Map<String, PackageEntry> entries = new TreeMap<>();
    private final Path work;

    SkillEditPackage() throws IOException {
        work = Files.createTempDirectory("skill-edit-");
    }

    @Override public void close() throws IOException {
        FileSystemUtils.deleteRecursively(work);
    }

    private static DomainBadRequestException invalid() {
        return new DomainBadRequestException("error.skill.editor.invalid");
    }

    private static DomainBadRequestException integrity() {
        return new DomainBadRequestException("error.skill.editor.integrity");
    }

    static void verify(SkillFile file, byte[] content) {
        try {
            if (content.length != file.getFileSize() || !HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content)).equalsIgnoreCase(file.getSha256())) {
                throw integrity();
            }
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static byte[] read(InputStream input, SkillFile file) throws IOException {
        if (file.getFileSize() < 0 || file.getFileSize() >= Integer.MAX_VALUE) throw invalid();
        byte[] bytes = input.readNBytes(file.getFileSize().intValue() + 1);
        verify(file, bytes);
        return bytes;
    }

    void load(InputStream bundle, List<SkillFile> originals) throws IOException {
        try (var zip = new ZipInputStream(bundle)) {
            Map<String, SkillFile> expected = new HashMap<>();
            originals.forEach(file -> expected.put(file.getFilePath(), file));
            for (var item = zip.getNextEntry(); item != null; item = zip.getNextEntry()) {
                SkillFile file = expected.remove(item.getName());
                if (file == null || item.isDirectory()) throw integrity();
                Path target = work.resolve(String.valueOf(entries.size()));
                Files.write(target, read(zip, file));
                entries.put(item.getName(), PackageEntry.streaming(item.getName(), file.getFileSize(),
                        file.getContentType(), () -> Files.newInputStream(target)));
            }
            if (!expected.isEmpty() || entries.size() != originals.size() || !entries.containsKey(DOCUMENT)) {
                throw integrity();
            }
        }
    }

    List<PackageEntry> entries() {
        return List.copyOf(entries.values());
    }

    private static void checkPath(Set<String> seen, String path) {
        try {
            if (path == null || path.length() > 500 || !path.equals(SkillPackagePolicy.normalizeEntryPath(path))
                    || !seen.add(SkillPackagePolicy.portableEntryKey(path))) throw invalid();
        } catch (IllegalArgumentException ex) {
            throw invalid();
        }
    }

    private void put(String path, byte[] content) {
        String mime = URLConnection.guessContentTypeFromName(path);
        if (entries.containsKey(path)) mime = entries.get(path).contentType();
        entries.put(path, new PackageEntry(path, content, content.length,
                mime == null ? "application/octet-stream" : mime));
    }

    void apply(SkillEditRequest request) {
        if (!request.confirmDistribution() || request.deletes() == null || request.writes() == null) throw invalid();
        Set<String> seen = new HashSet<>();
        for (String path : request.deletes()) {
            checkPath(seen, path);
            if (DOCUMENT.equals(path) || entries.remove(path) == null) throw invalid();
        }
        long total = 0;
        for (var change : request.writes()) {
            if (change == null || change.base64() == null) throw invalid();
            checkPath(seen, change.path());
            byte[] content;
            try {
                content = Base64.getDecoder().decode(change.base64());
            } catch (IllegalArgumentException ex) {
                throw invalid();
            }
            total += content.length;
            if (content.length > SkillPackagePolicy.MAX_SINGLE_FILE_SIZE || total > MAX_CHANGE_BYTES) throw invalid();
            put(change.path(), content);
        }
    }

    /** Keep the author's document and formatting, including YAML comments outside version lines. */
    static String updateHeader(String document, String version, String slug, JsonNode previous,
                               ObjectMapper json) throws IOException {
        var header = HEADER.matcher(document);
        String quoted = "\"" + version + "\"";
        if (!header.find()) {
            if (document.stripLeading().startsWith("---") || !previous.path("frontmatter").isEmpty()
                    || document.isBlank()) throw invalid();
            return "---\nname: " + slug + "\ndescription: "
                    + json.writeValueAsString(previous.path("description").asText(slug))
                    + "\nversion: " + quoted + "\n---\n" + document;
        }
        String yaml = header.group(2);
        String lineBreak = header.group(1);
        var root = ROOT_VERSION.matcher(yaml);
        yaml = root.find() ? root.replaceFirst("$1" + quoted) : yaml + "version: " + quoted + lineBreak;
        var nested = NESTED_VERSION.matcher(yaml);
        if (nested.find()) yaml = yaml.substring(0, nested.end(1)) + quoted + yaml.substring(nested.end());
        if (!previous.at("/frontmatter/name").isTextual() && !Pattern.compile("(?m)^name:").matcher(yaml).find()) {
            yaml = "name: " + slug + lineBreak + yaml;
        }
        return document.substring(0, header.start(2)) + yaml + document.substring(header.end(2));
    }

    SkillMetadata synchronize(String version, String slug, JsonNode previous, ObjectMapper json,
                              SkillMetadataParser parser) throws IOException {
        String document;
        try {
            document = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(entries.get(DOCUMENT).content())).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw invalid();
        }
        String updated = updateHeader(document, version, slug, previous, json);
        SkillMetadata parsed = parser.parse(updated);
        if (!version.equals(parsed.version())) throw invalid();
        put(DOCUMENT, updated.getBytes(StandardCharsets.UTF_8));
        if (entries.containsKey("_meta.json")) {
            try {
                JsonNode node = json.readerFor(JsonNode.class)
                        .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readValue(entries.get("_meta.json").content());
                if (!(node instanceof ObjectNode meta)) throw invalid();
                boolean latest = meta.path("latest") instanceof ObjectNode && meta.path("latest").has("version");
                if (latest) ((ObjectNode) meta.get("latest")).put("version", version);
                if (meta.has("version") || !latest) meta.put("version", version);
                put("_meta.json", json.writerWithDefaultPrettyPrinter().writeValueAsBytes(meta));
            } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
                throw invalid();
            }
        }
        // Imported packages may have a disambiguated registry slug and a separate display name.
        return new SkillMetadata(slug, parsed.description(), version, parsed.body(), parsed.frontmatter())
                .withDisplayNameOverride(previous.path("displayNameOverride").asText(null));
    }
}
