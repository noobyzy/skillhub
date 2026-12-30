package com.iflytek.skillhub.service;

import com.iflytek.skillhub.dto.SkillDiscoveryResponse.Recommendation;
import com.iflytek.skillhub.search.SkillDiscoveryQueryService.StepMatch;
import java.util.Arrays;
import java.util.List;

/** One numeric vector per verified version, in the same order the client receives it. */
final class DiscoveryAssignment {
    private static final int SPECIALIST_BONUS = 3;
    private static final int DISTINCT_BONUS = 5;

    static final class Scores {
        private final int[] quality;
        private final int mask;

        Scores(int steps, List<StepMatch> matches) {
            quality = new int[steps];
            int bits = 0;
            for (var match : matches) {
                int index = match.stepId() - 1;
                quality[index] = match.score() + (match.specialist() ? SPECIALIST_BONUS : 0);
                bits |= 1 << index;
            }
            mask = bits;
        }
    }

    static Recommendation recommend(int steps, List<Scores> skills) {
        if (steps < 1 || steps > 8) throw new IllegalArgumentException("Expected 1 to 8 steps");
        var primary = new DiscoveryAssignment(steps, false);
        var minimum = new DiscoveryAssignment(steps, true);
        int covered = 0;
        int[] sums = new int[1 << steps];
        for (int i = 0; i < skills.size(); i++) {
            var skill = skills.get(i);
            for (int subset = 1; subset <= skill.mask; subset++) {
                sums[subset] = sums[subset & (subset - 1)] + skill.quality[Integer.numberOfTrailingZeros(subset)];
            }
            // A new state has a larger mask. Descending order spends this skill at most once.
            for (int before = covered; before >= 0; before--) {
                if (primary.choices[before] == null) continue;
                int available = skill.mask & ~before;
                for (int add = available; add != 0; add = (add - 1) & available) {
                    primary.offer(before, add, sums[add], i + 1);
                    minimum.offer(before, add, sums[add], i + 1);
                }
            }
            covered |= skill.mask;
        }
        return new Recommendation(primary.result(covered), minimum.result(covered));
    }

    private final boolean minimize;
    private final int[] count;
    private final int[] quality;
    private final int[][] choices;

    private DiscoveryAssignment(int steps, boolean minimize) {
        this.minimize = minimize;
        count = new int[1 << steps];
        quality = new int[1 << steps];
        choices = new int[1 << steps][];
        choices[0] = new int[steps];
    }

    private void offer(int before, int add, int score, int index) {
        int target = before | add;
        int nextCount = count[before] + 1;
        int nextQuality = quality[before] + score;
        if (choices[target] != null) {
            // Keep the first solution on ties, even when later pages arrive.
            if (minimize) {
                if (nextCount > count[target] || (nextCount == count[target] && nextQuality <= quality[target])) return;
            } else if (nextQuality + DISTINCT_BONUS * nextCount <= quality[target] + DISTINCT_BONUS * count[target]) {
                return;
            }
        }
        count[target] = nextCount;
        quality[target] = nextQuality;
        if (choices[target] == null) choices[target] = new int[choices[before].length];
        System.arraycopy(choices[before], 0, choices[target], 0, choices[before].length);
        for (int bits = add; bits != 0; bits &= bits - 1) {
            choices[target][Integer.numberOfTrailingZeros(bits)] = index;
        }
    }

    private List<Integer> result(int mask) {
        return Arrays.stream(choices[mask]).boxed().toList();
    }
}
