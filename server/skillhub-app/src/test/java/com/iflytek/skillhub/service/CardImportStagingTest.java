package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class CardImportStagingTest {
    @TempDir Path directory;

    @Test void checksumCoversAllBuffersAndFailurePreservesPreviousOffset() throws Exception {
        var service = new CardImportStaging(directory, new ObjectMapper(), new SkillMetadataParser());
        var batch = UUID.randomUUID();
        byte[] data = new byte[129001];
        data[data.length-1] = 123;
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        var file = new MockMultipartFile("file", data);
        assertThat(service.append("owner",batch,"archive",0,digest,file)).isEqualTo(data.length);
        assertThat(service.offset("other",batch,"archive")).isZero();
        assertThatThrownBy(() -> service.append("owner",batch,"archive",0,digest,file))
                .isInstanceOf(DomainBadRequestException.class);
        assertThatThrownBy(() -> service.append("owner",batch,"archive",data.length,"bad",file))
                .isInstanceOf(DomainBadRequestException.class);
        assertThat(service.offset("owner",batch,"archive")).isEqualTo(data.length);
        assertThatThrownBy(() -> service.offset("owner",batch,"../evil"))
                .isInstanceOf(DomainBadRequestException.class);
    }

    @Test void readinessIsOptionalButIsNeverGuessedFromArbitraryText() {
        var card = new ObjectMapper().createObjectNode();
        card.putObject("identity").put("name","demo");
        card.putObject("capability").putArray("special_capability").add("CUA");
        CardImportStaging.validateCard(card);
        var dependency = card.putObject("dependency");
        for (String value : new String[]{"yes","no"}) {
            dependency.put("is_ootb",value);
            CardImportStaging.validateCard(card);
        }
        dependency.put("is_ootb","unknown");
        assertThatThrownBy(() -> CardImportStaging.validateCard(card)).isInstanceOf(DomainBadRequestException.class);
    }

    private void upload(CardImportStaging service, UUID batch, String kind, byte[] data) throws Exception {
        var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        service.append("owner", batch, kind, 0, hash, new MockMultipartFile("file", data));
    }

    private static byte[] archive(String filename, byte[] content) throws Exception {
        var data = new ByteArrayOutputStream();
        try (var tar = new TarArchiveOutputStream(new GZIPOutputStream(data))) {
            var entry = new TarArchiveEntry(filename);
            entry.setSize(content.length);
            tar.putArchiveEntry(entry);
            tar.write(content);
            tar.closeArchiveEntry();
        }
        return data.toByteArray();
    }

    private static final String CARD = """
            {"identity":{"name":"different-name","description":"first"},
             "capability":{"special_capability":["CUA"]},
             "source":{"file_path":"example.tar.gz::folder/SKILL.md"}}
            """;

    @Test void pairsByPathAndRetainsOriginalDocumentAndBatchFields() throws Exception {
        var service = new CardImportStaging(directory, new ObjectMapper(), new SkillMetadataParser());
        var batch = UUID.randomUUID();
        byte[] original = "# No frontmatter\n\nText\n".getBytes(StandardCharsets.UTF_8);
        upload(service, batch, "archive", archive("folder/SKILL.md", original));
        var document = """
                {"generated_at":"2026-01-01","cards":{"old-key":%s}}
                """.formatted(CARD);
        upload(service, batch, "cards", document.getBytes(StandardCharsets.UTF_8));
        var item = service.prepare("owner",batch).getFirst();
        assertThat(item.metadata().name()).isEqualTo("different-name");
        assertThat(item.metadata().version()).isEqualTo("0.0.1");
        assertThat(item.card().get("generated_at").asText()).isEqualTo("2026-01-01");
        assertThat(item.card().get("card_key").asText()).isEqualTo("old-key");
        assertThat(item.files().getFirst().content()).containsExactly(original);
        assertThatThrownBy(() -> service.item("other", batch, 0)).isInstanceOf(DomainBadRequestException.class);
        service.discard("owner",batch);
        assertThat(service.offset("owner",batch,"archive")).isZero();
    }

    @Test void rejectsRepeatedKeysAndMismatchedOrEscapingPathsBeforePublish() throws Exception {
        var service = new CardImportStaging(directory, new ObjectMapper(), new SkillMetadataParser());
        var duplicate = "{\"cards\":{\"k\":" + CARD + ",\"k\":" + CARD + "}}";
        var valid = "{\"cards\":{\"k\":" + CARD + "}}";
        for (String path : new String[]{"folder/SKILL.md", "another/SKILL.md", "../folder/SKILL.md"}) {
            var batch = UUID.randomUUID();
            upload(service, batch, "archive", archive(path, "# example".getBytes(StandardCharsets.UTF_8)));
            upload(service, batch, "cards", (path.equals("folder/SKILL.md") ? duplicate : valid)
                    .getBytes(StandardCharsets.UTF_8));
            assertThatThrownBy(() -> service.prepare("owner",batch)).isInstanceOf(DomainBadRequestException.class);
            assertThatThrownBy(() -> service.item("owner",batch,0)).isInstanceOf(DomainBadRequestException.class);
        }
    }
}
