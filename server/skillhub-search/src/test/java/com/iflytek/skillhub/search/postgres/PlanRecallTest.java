package com.iflytek.skillhub.search.postgres;

import jakarta.persistence.Query;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PlanRecallTest {
    @Test
    void keepsEmptyStepsOrderAndIndependentQuotas() {
        var statement = mock(Query.class);
        when(statement.getResultList()).thenReturn(List.of(
                new Object[]{50L, true, 5L, 0},
                new Object[]{10L, false, 1L, 0},
                new Object[]{10L, false, 1L, 2}));
        var channels = PlanRecall.collect(statement, 3, 100);
        assertThat(channels).hasSize(3);
        assertThat(channels.get(0)).extracting(row -> row[0]).containsExactly(50L, 10L);
        assertThat(channels.get(1)).isEmpty();
        assertThat(channels.get(2)).hasSize(1);
        assertThat(channels.get(2).getFirst()).containsExactly(10L, false, 1L);
        verify(statement).setParameter("quota0", 15);
        verify(statement).setParameter("quota1", 15);
        verify(statement).setParameter("quota2", 30);
    }

    @Test
    void respectsSmallTopKForAllStepsAndOverview() {
        var statement = mock(Query.class);
        when(statement.getResultList()).thenReturn(List.of());
        assertThat(PlanRecall.collect(statement, 9, 10)).hasSize(9).allMatch(List::isEmpty);
        for (int i = 0; i < 9; i++) verify(statement).setParameter("quota" + i, 10);
    }

    @Test
    void preselectionIsTheUnionOfWholeQueriesAndStillWorksWithoutFullTextTerms() {
        var statement = mock(Query.class);
        var a = new PlanRecall.Input("first", "x & y");
        var b = new PlanRecall.Input("second", "z:*");
        var c = new PlanRecall.Input("42", null);
        PlanRecall.bindWords(statement, List.of(a, b, c, c));
        verify(statement).setParameter("anyTerms", "(x & y) | (z:*)");
        verify(statement).setParameter("texts", List.of("first", "second", "42"));
        verify(statement).setParameter("task3", "42");
        assertThat(PlanRecall.lexicalSql("FROM skill s WHERE 1=1 ", List.of(c, c)))
                .contains("title_key IN :texts").doesNotContain("to_tsquery", ":anyTerms");
    }

    @Test
    void keepsEligibilityBeforeLimitsAndBindsRatherThanInterpolatingInput() {
        String base = "FROM skill s WHERE 1=1 AND allow_read AND card_match ";
        var lexical = PlanRecall.lexicalSql(base, List.of(
                new PlanRecall.Input("foo'bar", null), new PlanRecall.Input("title", "specificterm")));
        assertThat(lexical).containsOnlyOnce("allow_read AND card_match")
                .contains(":task0", ":terms1", "ORDER BY channel, exact_match DESC, weight DESC, skill_id")
                .doesNotContain("foo'bar", "specificterm", ":terms0");
        assertThat(lexical.indexOf("card_match")).isLessThan(lexical.indexOf("LIMIT"));
        String vector = PlanRecall.vectorSql(base, "registry_fingerprint", 9);
        assertThat(vector).containsOnlyOnce("allow_read AND card_match")
                .contains("e.version_id=latest.id", "e.input_hash=registry_fingerprint", "e.generation=:generation",
                        ":embedding0", ":embedding8", ":quota8").doesNotContain(":embedding9");
        assertThat(vector.indexOf("e.input_hash")).isLessThan(vector.indexOf("LIMIT"));
    }
}
