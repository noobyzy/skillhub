package com.iflytek.skillhub.search.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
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
                {"selections":[{"id":1,"stepIds":[1,9],"excerpt":2},{"id":2,"stepIds":[2],"excerpt":33}]}
                """), mapper.readTree("""
                {"selections":[{"id":1,"stepIds":[2],"excerpt":0}]}
                """));
        assertThat(plan.select(selector, "test", candidates)).containsOnly(
                entry(0, new DiscoveryTaskPlan.Match("Transcribes audio", List.of(1))));
        assertThatThrownBy(() -> plan.select(selector, "test", candidates)).isInstanceOf(DiscoveryUnavailableException.class);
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
