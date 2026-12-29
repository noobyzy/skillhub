package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iflytek.skillhub.domain.namespace.SlugValidator;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadata;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import com.iflytek.skillhub.domain.skill.validation.PackageEntry;
import com.iflytek.skillhub.domain.skill.validation.SkillPackagePolicy;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

/** User-scoped append-only uploads. Archive paths are data, never host filenames. */
@Service
public class CardImportStaging {
    private final Path base;
    private final ObjectMapper json;
    private final SkillMetadataParser parser;
    private final Map<Path, List<Item>> plans = new ConcurrentHashMap<>();

    public record Item(String ref, ObjectNode card, SkillMetadata metadata, List<PackageEntry> files,
                       Map<String,String> hashes, String versionSource, boolean versionConflict) {}
    private record Staged(Path path, long size, String hash) {}

    public CardImportStaging(@Value("${skillhub.cards.staging:${SKILLHUB_DATA_DIR:/data/skillhub}/imports}") Path base,
                             ObjectMapper json, SkillMetadataParser parser) {
        this.base = base;
        this.json = json;
        this.parser = parser;
    }

    static DomainBadRequestException invalid(String message) {
        return new DomainBadRequestException("error.skill.publish.package.invalid", message);
    }

    private Path folder(String user, UUID batch) {
        return base.resolve(UUID.nameUUIDFromBytes(user.getBytes(StandardCharsets.UTF_8)) + "-" + batch);
    }

    private Path part(Path folder, String kind) {
        if (!Set.of("archive", "cards").contains(kind)) throw invalid("archive | cards");
        return folder.resolve(kind);
    }

    public synchronized long offset(String user, UUID batch, String kind) throws IOException {
        Path file = part(folder(user, batch), kind);
        return Files.exists(file) ? Files.size(file) : 0;
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public synchronized long append(String user, UUID batch, String kind, long offset, String expected,
                                    MultipartFile chunk) throws IOException {
        Path dir = folder(user, batch);
        if (plans.containsKey(dir) || offset != offset(user, batch, kind) || chunk.isEmpty()) {
            throw invalid("offset");
        }
        Files.createDirectories(dir);
        Path file = part(dir, kind);
        MessageDigest hash = sha256();
        try (var out = new RandomAccessFile(file.toFile(), "rw"); var input = chunk.getInputStream()) {
            out.seek(offset);
            try {
                byte[] buffer = new byte[65536];
                for (int n; (n = input.read(buffer)) != -1;) {
                    hash.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                if (!HexFormat.of().formatHex(hash.digest()).equalsIgnoreCase(expected)
                        || out.length() != offset + chunk.getSize()) throw invalid("SHA-256");
                Files.setLastModifiedTime(dir, java.nio.file.attribute.FileTime.from(Instant.now()));
                return out.length();
            } catch (Exception e) {
                out.setLength(offset);
                throw e;
            }
        }
    }

    public synchronized List<Item> prepare(String user, UUID batch) throws IOException {
        Path dir = folder(user, batch);
        if (plans.containsKey(dir)) {
            Files.setLastModifiedTime(dir, java.nio.file.attribute.FileTime.from(Instant.now()));
            return plans.get(dir);
        }
        if (!Files.isRegularFile(part(dir,"archive")) || !Files.isRegularFile(part(dir,"cards"))) {
            throw invalid("archive + cards");
        }
        Path work = dir.resolve("staged");
        FileSystemUtils.deleteRecursively(work);
        Files.createDirectories(work);
        try {
            JsonNode document = json.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(part(dir,"cards").toFile());
            if (document == null || !document.path("cards").isObject() || document.path("cards").isEmpty()
                    || (document.has("total_skills") && (!document.get("total_skills").isIntegralNumber()
                    || document.get("total_skills").asLong() != document.path("cards").size()))) {
                throw invalid("cards / total_skills");
            }
            Map<String,ObjectNode> cards = new TreeMap<>();
            Set<String> sources = new HashSet<>();
            for (var field : document.path("cards").properties()) {
                JsonNode node = field.getValue();
                if (!(node instanceof ObjectNode card)) throw invalid("card");
                String ref = card.path("source").path("file_path").asText("");
                String[] parts = ref.split("::", 2);
                if (parts.length != 2 || !parts[1].endsWith("/SKILL.md") || !sources.add(parts[1])) {
                    throw invalid("source.file_path: " + ref);
                }
                validateCard(card);
                card.put("card_key", field.getKey());
                if (document.hasNonNull("generated_at")) card.set("generated_at", document.get("generated_at"));
                cards.put(ref, card);
            }
            var entries = extract(part(dir, "archive"), work);
            var result = new ArrayList<Item>();
            Set<String> slugs = new HashSet<>();
            for (var pair : cards.entrySet()) {
                result.add(buildItem(pair.getKey(), pair.getValue(), entries, slugs));
            }
            plans.put(dir, List.copyOf(result));
            Files.setLastModifiedTime(dir, java.nio.file.attribute.FileTime.from(Instant.now()));
            return plans.get(dir);
        } catch (DomainBadRequestException e) {
            FileSystemUtils.deleteRecursively(work);
            throw e;
        } catch (IllegalArgumentException | IOException e) {
            FileSystemUtils.deleteRecursively(work);
            throw invalid("tar.gz / JSON");
        }
    }

    static void validateCard(ObjectNode card) {
        var caps = card.path("capability").path("special_capability");
        if (!caps.isArray() || card.path("identity").path("name").asText("").isBlank()) {
            throw invalid("identity.name / special_capability");
        }
        Set<String> names = new HashSet<>();
        for (JsonNode value : caps) {
            if (!value.isTextual() || !names.add(value.asText())) throw invalid("special_capability");
        }
        if (names.isEmpty() || names.size() > 3 || (names.contains("其他") && names.size() > 1)) {
            throw invalid("special_capability");
        }
        JsonNode ootb = card.path("dependency").path("is_ootb");
        if (!ootb.isMissingNode() && !Set.of("yes","no").contains(ootb.asText(""))) {
            throw invalid("dependency.is_ootb: yes | no");
        }
    }

    private NavigableMap<String,Staged> extract(Path archive, Path work) throws IOException {
        NavigableMap<String,Staged> entries = new TreeMap<>();
        try (var in = new TarArchiveInputStream(new GZIPInputStream(
                new BufferedInputStream(Files.newInputStream(archive))))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.isDirectory()) continue;
                if (!entry.isFile() || entry.isSymbolicLink() || entry.isLink() || entry.isSparse()
                        || !entry.isCheckSumOK()) throw invalid("tar entry");
                String name = SkillPackagePolicy.normalizeEntryPath(entry.getName());
                if (entries.containsKey(name) || !name.equals(entry.getName())) throw invalid(name);
                Path dest = work.resolve(Integer.toString(entries.size()));
                MessageDigest digest = sha256();
                long size;
                try (var out = new DigestOutputStream(Files.newOutputStream(dest, StandardOpenOption.CREATE_NEW), digest)) {
                    size = in.transferTo(out);
                }
                if (size != entry.getSize()) throw invalid(name);
                entries.put(name, new Staged(dest, size, HexFormat.of().formatHex(digest.digest())));
            }
        }
        return entries;
    }

    private Item buildItem(String ref, ObjectNode card, NavigableMap<String,Staged> all, Set<String> slugs) throws IOException {
        String document = ref.split("::", 2)[1];
        String prefix = document.substring(0, document.lastIndexOf('/') + 1);
        if (!all.containsKey(document)) throw invalid(ref);
        List<PackageEntry> files = new ArrayList<>();
        Map<String,String> hashes = new TreeMap<>();
        for (var pair : all.tailMap(prefix, true).entrySet()) {
            if (!pair.getKey().startsWith(prefix)) break;
            String name = pair.getKey().substring(prefix.length());
            Staged file = pair.getValue();
            String mime = URLConnection.guessContentTypeFromName(name);
            files.add(PackageEntry.streaming(name, file.size(), mime == null ? "application/octet-stream" : mime,
                    () -> Files.newInputStream(file.path())));
            hashes.put(name, file.hash());
        }
        String raw = Files.readString(all.get(document).path());
        String title = card.path("identity").path("name").asText();
        String slug = SlugValidator.slugify(title);
        if (!slugs.add(slug)) {
            String folder = prefix.substring(0, prefix.length()-1);
            String alternative = SlugValidator.normalize(folder.substring(folder.lastIndexOf('/')+1));
            if (!SlugValidator.isValid(alternative) || !slugs.add(alternative)) {
                alternative = slug.substring(0,Math.min(50,slug.length())) + "-" +
                        HexFormat.of().formatHex(sha256().digest(ref.getBytes(StandardCharsets.UTF_8)),0,5);
                if (!slugs.add(alternative)) throw invalid(ref);
            }
            slug = alternative;
        }
        SkillMetadata parsed;
        if (!raw.stripLeading().startsWith("---")) {
            String description = card.path("identity").path("description").asText("");
            if (description.isBlank()) description = raw.lines().filter(l -> !l.isBlank() && !l.startsWith("#"))
                    .findFirst().orElse(title);
            parsed = new SkillMetadata(title, description, null, raw, Map.of());
        } else {
            try { parsed = parser.parse(raw); }
            catch (DomainBadRequestException e) {
                if (!"error.skill.metadata.requiredField.missing".equals(e.messageCode())) throw e;
                parsed = parser.parse(raw.stripLeading().replaceFirst("^---\\s*\\n", "---\nname: " + slug + "\n"));
            }
        }
        String meta = "";
        if (all.containsKey(prefix + "_meta.json")) {
            var value = json.readTree(all.get(prefix + "_meta.json").path().toFile());
            meta = value.path("version").asText(value.path("latest").path("version").asText(""));
        }
        boolean specified = parsed.version() != null && !parsed.version().isBlank();
        String version = !meta.isBlank() ? meta : specified ? parsed.version() : "0.0.1";
        if (!version.matches("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}")) throw invalid(ref);
        var metadata = new SkillMetadata(slug, parsed.description(), version, parsed.body(), parsed.frontmatter())
                .withDisplayNameOverride(title);
        return new Item(ref, card, metadata, List.copyOf(files), Map.copyOf(hashes),
                !meta.isBlank() ? "_meta.json" : specified ? "SKILL.md" : "default",
                specified && !meta.isBlank() && !meta.equals(parsed.version()));
    }

    public Item item(String user, UUID batch, int index) {
        var items = plans.get(folder(user, batch));
        if (items == null || index < 0 || index >= items.size()) throw invalid("preview");
        return items.get(index);
    }

    public synchronized void discard(String user, UUID batch) throws IOException {
        Path path = folder(user,batch);
        plans.remove(path);
        FileSystemUtils.deleteRecursively(path);
    }

    @Scheduled(fixedDelay = 3600000)
    public synchronized void cleanup() throws IOException {
        if (!Files.isDirectory(base)) return;
        try (var paths = Files.list(base)) {
            for (Path path : paths.toList()) {
                if (path.getFileName().toString().matches("[a-f0-9-]{36}-[a-f0-9-]{36}")
                        && Files.getLastModifiedTime(path).toInstant().isBefore(Instant.now().minus(1, ChronoUnit.DAYS))) {
                    plans.remove(path);
                    FileSystemUtils.deleteRecursively(path);
                }
            }
        }
    }
}
