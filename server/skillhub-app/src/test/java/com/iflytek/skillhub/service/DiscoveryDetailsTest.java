package com.iflytek.skillhub.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.dto.SkillDiscoveryRequest;
import org.junit.jupiter.api.Test;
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
        var missing = mapper.valueToTree(DiscoveryDetails.evaluation(mapper.readTree("""
                {"platform":{"os":["mystery"]},"quality":{"safety":{"level":"Invalid"}}}
                """)));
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
}
