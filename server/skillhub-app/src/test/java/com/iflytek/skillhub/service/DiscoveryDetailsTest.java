package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.dto.SkillDiscoveryRequest;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.dto.SkillSearchFilters;
import com.iflytek.skillhub.search.SkillCardFilters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;

class DiscoveryDetailsTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void stableDeclarationsAndUnknownSignals() throws Exception {
        var doc = mapper.readTree("""
                {"name":"slug-2","frontmatter":{"name":"slug","description":"original"},"configuredAt":"yesterday",
                "skillCard":{"dependency":{"is_ootb":"no"},"platform":{"os":["win","win","linux","macos","ios","Android","HarmonyOS"]}}}
                """);
        assertThat(DiscoveryDetails.declared(doc).name()).isEqualTo("slug");
        assertThat(DiscoveryDetails.declared(doc).description()).isEqualTo("original");
        var evaluation = DiscoveryDetails.evaluation(doc.path("skillCard"));
        assertThat(evaluation.ootb()).isEqualTo("no");
        assertThat(evaluation.os()).isEqualTo("universal");
        assertThat(evaluation.supportedOs()).containsExactlyElementsOf(SkillCardFilters.SYSTEMS);
        var missing = mapper.valueToTree(DiscoveryDetails.evaluation(mapper.readTree("""
                {"platform":{"os":["mystery"]},"quality":{"safety":{"level":"Invalid"}}}
                """)));
        assertThat(missing.path("supportedOs").isArray()).isTrue();
        assertThat(missing.path("supportedOs").size()).isZero();
        assertThat(missing.path("os").isNull()).isTrue();
        assertThat(missing.path("capabilities").isArray()).isTrue();
        assertThat(missing.path("quality").size()).isEqualTo(5);
        assertThat(missing.at("/quality/safety").isNull()).isTrue();
    }

    @Test
    void equivalentSetsHaveTheSameFingerprintInputs() throws Exception {
        var request = SkillDiscoveryRequest.parse(mapper.readTree("""
                {"task":"data","filters":{"labels":["frontend","code","code"],"capabilities":["数据分析","PPT"],
                 "quality":{"cost_awareness":{"min":"Average"}}}}
                """));
        var reordered = SkillDiscoveryRequest.parse(mapper.readTree("""
                {"task":"data","filters":{"labels":["code","frontend"],"capabilities":["PPT","数据分析"],
                 "quality":{"cost_awareness":{"in":["Good","Average","Good"]}}}}
                """));
        assertThat(request.filters().labels()).isEqualTo(reordered.filters().labels());
        assertThat(request.filters().cardFilters()).isEqualTo(reordered.filters().cardFilters());
        assertThat(request.filters().cardFilters().quality().get("cost_awareness")).containsExactly("Average", "Good");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"os\":[]}", "{\"os\":null}", "{\"os\":[false]}", "{\"os\":[null]}",
            "{\"os\":[\"universal\",\"unknown\"]}", "{\"os\":[\"universal\"],\"supportedOs\":[\"win\"]}",
            "{\"supportedOs\":[\"win\"]}", "{\"os\":\"universal\",\"supportedOs\":[\"win\"]}",
            "{\"os\":\"nonUniversal\",\"supportedOs\":null}", "{\"os\":\"nonUniversal\",\"supportedOs\":[]}",
            "{\"os\":\"nonUniversal\",\"supportedOs\":\"win\"}", "{\"os\":\"nonUniversal\",\"supportedOs\":[\"Windows\"]}",
            "{\"os\":\"nonUniversal\",\"supportedOs\":[\"android\"]}", "{\"os\":\"nonUniversal\",\"supportedOs\":[null]}",
            "{\"os\":\"nonUniversal\",\"supportedOs\":[\"win\",\"linux\",\"ios\",\"HarmonyOS\",\"Android\",\"macos\",\"win\"]}"
    })
    void invalidSystemSelectionsAreRejected(String json) {
        assertThatThrownBy(() -> SkillSearchFilters.parse(mapper.readTree(json)))
                .isInstanceOf(DomainBadRequestException.class);
    }

    @Test
    void normalizedSelectionAndVersionProjection() throws Exception {
        for (String legacy : java.util.List.of("{}", "{\"os\":\"nonUniversal\"}", "{\"os\":\"universal\"}")) {
            assertThat(SkillSearchFilters.parse(mapper.readTree(legacy)).cardFilters().supportedOs()).isEmpty();
        }
        var both = SkillSearchFilters.parse(mapper.readTree("""
                {"os":"nonUniversal","supportedOs":["linux","win","linux"]}
                """));
        var reordered = SkillSearchFilters.parse(mapper.readTree("""
                {"os":["nonUniversal","nonUniversal"],"supportedOs":["win","linux"]}
                """));
        assertThat(both.cardFilters().supportedOs()).containsExactly("win", "linux");
        assertThat(both.cardFilters()).isEqualTo(reordered.cardFilters());
        var union = SkillSearchFilters.parse(mapper.readTree("""
                {"os":["nonUniversal","universal","nonUniversal"],"supportedOs":["linux","win","linux"]}
                """));
        assertThat(union.cardFilters().os()).containsExactly("universal", "nonUniversal");
        assertThat(union.cardFilters().supportedOs()).containsExactly("win", "linux");
        assertThat(union.cardFilters()).isNotEqualTo(both.cardFilters());
        assertThat(SkillSearchFilters.parse(mapper.readTree("""
                {"os":["universal","nonUniversal"]}
                """)).cardFilters()).isNotEqualTo(SkillCardFilters.NONE);
        var one = SkillSearchFilters.parse(mapper.readTree("""
                {"os":"nonUniversal","supportedOs":["win"]}
                """));
        assertThat(one.cardFilters()).isNotEqualTo(both.cardFilters());
        var version = DiscoveryDetails.evaluation(mapper.readTree("""
                {"platform":{"os":["linux","win","macos","win"]}}
                """));
        assertThat(version.os()).isEqualTo("nonUniversal");
        assertThat(version.supportedOs()).containsExactly("win", "linux", "macos");
    }
}
