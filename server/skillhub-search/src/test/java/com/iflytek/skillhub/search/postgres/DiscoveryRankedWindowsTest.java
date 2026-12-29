package com.iflytek.skillhub.search.postgres;

import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryRankedWindowsTest {
    private final AtomicLong now = new AtomicLong(1);
    private final DiscoveryRankedWindows windows = new DiscoveryRankedWindows(now::get, Duration.ofNanos(10), 2);
    private final List<Object[]> original = List.of(new Object[]{2L, false}, new Object[]{1L, false});

    @Test
    void restoresRankWithFreshRowsOnlyAndRejectsChangedVersions() {
        windows.remember("first", original);
        var fresh = List.of(new Object[]{1L, true}, new Object[]{2L, true});
        assertThat(windows.restore("first", fresh)).containsExactly(fresh.get(1), fresh.get(0));
        assertThatThrownBy(() -> windows.restore("first", fresh.subList(0, 1)))
                .isInstanceOf(DomainBadRequestException.class);
        assertThatThrownBy(() -> windows.restore("first", List.of(new Object[]{3L}, new Object[]{1L})))
                .isInstanceOf(DomainBadRequestException.class);
        assertThatThrownBy(() -> windows.restore("first", List.of(new Object[]{2L}, new Object[]{2L})))
                .isInstanceOf(DomainBadRequestException.class);
    }

    @Test
    void evictsOldestWindowAndDoesNotExtendLifetimeWhenPaging() {
        windows.remember("first", original);
        windows.remember("second", original);
        windows.remember("third", original);
        assertThat(windows.restore("first", original)).isNull();
        now.addAndGet(9);
        assertThat(windows.restore("second", original)).isNotNull();
        now.incrementAndGet();
        assertThat(windows.restore("second", original)).isNull();
    }
}
