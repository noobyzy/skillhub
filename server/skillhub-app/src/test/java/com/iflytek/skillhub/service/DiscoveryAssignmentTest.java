package com.iflytek.skillhub.service;

import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.StepMatch;
import com.iflytek.skillhub.service.DiscoveryAssignment.Scores;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryAssignmentTest {
    private static Scores scores(int... values) {
        var rows = new ArrayList<StepMatch>();
        for (int i = 0; i < values.length; i++) {
            if (values[i] != 0) rows.add(new StepMatch(i + 1, values[i], false, ""));
        }
        return new Scores(values.length, rows);
    }

    @Test
    void assignsAcrossStepsInsteadOfSpendingTheVersatileOptionFirst() {
        var result = DiscoveryAssignment.recommend(3, List.of(scores(94, 95, 0), scores(92, 0, 0), scores(0, 65, 0)));
        assertThat(result.primary()).containsExactly(2, 1, 0);
        assertThat(result.minimum()).containsExactly(1, 1, 0);
    }

    @Test
    void keepsStrongSharedMatchOverWeakAlternativeAndPrefersCloseSpecialist() {
        var initial = List.of(scores(93, 95), scores(65, 0));
        assertThat(DiscoveryAssignment.recommend(2, initial).primary()).containsExactly(1, 1);
        var more = new ArrayList<>(initial);
        more.add(new Scores(2, List.of(new StepMatch(1, 87, true, ""))));
        assertThat(DiscoveryAssignment.recommend(2, more).primary()).containsExactly(3, 1);
    }

    @Test
    void exactCoverBeatsLargestFirstAndPrefersQualityThenStableOrder() {
        var result = DiscoveryAssignment.recommend(6, List.of(
                scores(99, 99, 99, 99, 0, 0), scores(70, 70, 0, 0, 70, 0), scores(0, 0, 90, 90, 0, 90),
                scores(90, 90, 0, 0, 90, 0), scores(90, 90, 0, 0, 90, 0)));
        assertThat(result.minimum()).containsExactly(4, 4, 3, 3, 4, 3);
        assertThat(result.primary()).containsExactly(1, 1, 1, 1, 4, 3);
    }

    @Test
    void preservesUnmatchedStepsIncludingTheLastBitAndEmptyPages() {
        assertThat(DiscoveryAssignment.recommend(2, List.of()).minimum()).containsExactly(0, 0);
        var result = DiscoveryAssignment.recommend(8, List.of(scores(80, 0, 0, 0, 0, 0, 0, 100)));
        assertThat(result.minimum()).containsExactly(1, 0, 0, 0, 0, 0, 0, 1);
        assertThat(result.primary()).isEqualTo(result.minimum());
    }

    @Test
    void continuationsAreBoundedImmutableIndependentAndExpire() {
        var clock = new AtomicLong();
        var cache = new DiscoveryPlanHistory(clock::get, 2);
        var page = new ArrayList<>(List.of(scores(95, 90)));
        String cursor = cache.save("20.digest", "auto", page);
        page.add(scores(93, 0));
        String other = cache.save("20.digest", "auto", page);
        assertThat(cursor).isNotEqualTo(other).hasSize(67);
        assertThat(cache.resume(cursor, "auto").scores()).hasSize(1);
        assertThat(cache.resume(other, "auto").cursor()).isEqualTo("20.digest");
        assertThat(cache.resume(other, "auto").scores()).hasSize(2);
        assertThatThrownBy(() -> cache.resume(cursor, "manual")).isInstanceOf(DomainBadRequestException.class);
        cache.save("40.digest", "auto", page);
        assertThatThrownBy(() -> cache.resume(cursor, "auto")).isInstanceOf(DomainBadRequestException.class);
        clock.set(Duration.ofMinutes(10).toNanos());
        assertThatThrownBy(() -> cache.resume(other, "auto")).isInstanceOf(DomainBadRequestException.class);
    }
}
