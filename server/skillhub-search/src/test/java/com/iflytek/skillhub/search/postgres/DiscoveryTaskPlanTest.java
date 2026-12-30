package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.StepMatch;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiscoveryTaskPlanTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final DiscoveryTaskSelector selector = mock(DiscoveryTaskSelector.class);

    @Test
    void manualStepsAreLiteralAndEachGetsARecallSlotBeforeTheOverview() {
        var plan = DiscoveryTaskPlan.manual("  audio\n\n  xlsx  \r\nslides ");
        assertThat(plan.inputs()).containsExactly("audio", "xlsx", "slides", "audio；xlsx；slides");
        var a = new Object[]{1};
        var b = new Object[]{2};
        var c = new Object[]{3};
        var d = new Object[]{4};
        var channels = List.of(List.of(a, b, c), List.of(c, a), List.of(d, a), List.of(b, d));
        assertThat(DiscoveryTaskPlan.balance(channels, 3)).containsExactly(a, c, d);
        assertThat(DiscoveryTaskPlan.balance(channels, 10)).containsExactly(a, c, d, b);
    }

    @Test
    void plannerReusesOnlyTheSameTaskReaderAndProvider() throws Exception {
        var cache = new DiscoveryQueryVectorCache();
        when(selector.identity()).thenReturn("model");
        when(selector.generate(any(), any(), any())).thenReturn(mapper.readTree("""
                {"summary":"Report","steps":["collect","assemble"],"constraints":["local only"]}
                """));
        var plan = DiscoveryTaskPlan.auto(selector, "task", "a", cache);
        assertThat(plan.constraints()).containsExactly("local only");
        assertThat(plan.inputs()).containsExactly("collect", "assemble", "Report");
        assertThat(DiscoveryTaskPlan.auto(selector, "task", "a", cache)).isEqualTo(plan);
        DiscoveryTaskPlan.auto(selector, "task", "b", cache);
        when(selector.identity()).thenReturn("replacement");
        DiscoveryTaskPlan.auto(selector, "task", "a", cache);
        verify(selector, times(3)).generate(any(), any(), any());
    }

    @Test
    void preservesOnlyDocumentedStepsAndRejectsAnEntirelyInvalidBatch() throws Exception {
        var plan = DiscoveryTaskPlan.manual("audio\nxls");
        var candidates = List.of(new DiscoveryTaskSelector.Candidate("A", "Headline\nTranscribes audio"),
                new DiscoveryTaskSelector.Candidate("B", "Edits spreadsheets"));
        when(selector.generate(any(), any(), any())).thenReturn(mapper.readTree("""
                {"selections":[
                  {"id":1,"stepId":1,"score":75,"specialist":false,"excerpt":1},
                  {"id":1,"stepId":1,"score":98,"specialist":true,"excerpt":2},
                  {"id":1,"stepId":9,"score":85,"specialist":true,"excerpt":2},
                  {"id":2,"stepId":2,"score":90,"specialist":true,"excerpt":33},
                  {"id":2,"stepId":2,"score":0,"specialist":true,"excerpt":1},
                  {"id":2,"stepId":2,"score":101,"specialist":true,"excerpt":1},
                  {"id":2,"stepId":2,"score":"90","specialist":true,"excerpt":1},
                  {"id":2,"stepId":2,"score":90,"specialist":1,"excerpt":1}]}
                """), mapper.readTree("""
                {"selections":[{"id":1,"stepId":2,"score":85,"specialist":false,"excerpt":0}]}
                """));
        assertThat(plan.select(selector, "test", candidates)).containsOnly(entry(0, new DiscoveryTaskPlan.Match(
                "Transcribes audio", List.of(new StepMatch(1, 98, true, "Transcribes audio")))));
        assertThatThrownBy(() -> plan.select(selector, "test", candidates)).isInstanceOf(DiscoveryUnavailableException.class);
    }

    @Test
    void selectsIndependentGroundedEvidenceInOneRequest() throws Exception {
        var plan = DiscoveryTaskPlan.manual("audio\nxls");
        var candidates = List.of(new DiscoveryTaskSelector.Candidate("A", "Transcribes audio\nEdits spreadsheets"));
        when(selector.generate(any(), any(), any())).thenReturn(mapper.readTree("""
                {"selections":[{"id":1,"stepId":2,"score":92,"specialist":true,"excerpt":2},
                               {"id":1,"stepId":1,"score":75,"specialist":false,"excerpt":1}]}
                """));
        var matches = plan.select(selector, "test", candidates);
        assertThat(matches.get(0).stepMatches()).containsExactly(
                new StepMatch(1, 75, false, "Transcribes audio"), new StepMatch(2, 92, true, "Edits spreadsheets"));
        assertThat(matches.get(0).evidence()).isEqualTo("Edits spreadsheets");
        verify(selector).generate(any(), any(), any());
    }

    @Test
    void numberedExcerptsAreContiguousAndBounded() {
        String text = "🎤".repeat(350) + "\nTabbed\ttext";
        assertThat(DiscoveryTaskPlan.excerpts(text)).hasSize(5).allMatch(s -> text.contains(s)
                && s.codePointCount(0, s.length()) <= 160 && s.codePoints().noneMatch(Character::isISOControl));
    }

    @Test
    void autoDoesNotDisplayAFileAsItsOwnUnmatchedAction() throws Exception {
        when(selector.identity()).thenReturn("llm");
        when(selector.generate(any(), any(), any())).thenReturn(mapper.readTree("""
                {"summary":"访谈汇报","steps":["输入：访谈 MP3","转写录音","输出：文字","制作 PPT"],"constraints":[]}
                """));
        var plan = DiscoveryTaskPlan.auto(selector, "task", "reader", new DiscoveryQueryVectorCache());
        assertThat(plan.steps()).containsExactly("转写录音 · 输入：访谈 MP3 · 输出：文字", "制作 PPT");
        assertThat(DiscoveryTaskPlan.manual("输入：访谈 MP3\n转写录音").steps()).hasSize(2);
    }
}
