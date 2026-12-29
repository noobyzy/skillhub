package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.metadata.SkillMetadataParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.Path;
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
}
