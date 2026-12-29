package com.iflytek.skillhub.search.postgres;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DiscoveryQueryVectorCacheTest {
    private final AtomicLong clock = new AtomicLong();
    private final DiscoveryQueryVectorCache cache = new DiscoveryQueryVectorCache(clock::get, Duration.ofNanos(10), 3, 20);

    @Test
    void reusesAllVectorsForTheSameReaderAndGenerationWithoutExtendingLifetime() {
        var first = List.of("a", "b", "c");
        assertThat(cache.get("v1", "u", "task", () -> first)).isEqualTo(first);
        clock.set(9);
        assertThat(cache.get("v1", "u", "task", () -> List.of("drift"))).isEqualTo(first);
        assertThat(cache.get("v2", "u", "task", () -> List.of("new"))).containsExactly("new");
        assertThat(cache.get("v1", "user", "task", () -> List.of("user"))).containsExactly("user");
        clock.set(10);
        assertThat(cache.get("v1", "u", "task", () -> List.of("next"))).containsExactly("next");
    }

    @Test
    void boundsStorageAndNeverCachesErrors() {
        assertThatThrownBy(() -> cache.get("g", "u", "task", () -> { throw new DiscoveryUnavailableException(); }))
                .isInstanceOf(DiscoveryUnavailableException.class);
        assertThat(cache.get("g", "u", "task", () -> List.of("ok"))).containsExactly("ok");
        cache.get("g", "u", "b", () -> List.of("2"));
        cache.get("g", "u", "c", () -> List.of("3"));
        cache.get("g", "u", "d", () -> List.of("4"));
        assertThat(cache.get("g", "u", "task", () -> List.of("evicted"))).containsExactly("evicted");
        cache.get("g", "u", "e", () -> List.of("X".repeat(20)));
        assertThat(cache.get("g", "u", "task", () -> List.of("reload"))).containsExactly("reload");
    }

    @Test
    void simultaneousFirstPagesUseTheSameEmbeddingWithoutLockingDuringInference() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = executor.submit(() -> cache.get("g", "u", "t", () -> {
                started.countDown();
                try {
                    if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("timeout");
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return List.of("late");
            }));
            assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
            var winner = cache.get("g", "u", "t", () -> List.of("first"));
            release.countDown();
            assertThat(pending.get(3, TimeUnit.SECONDS)).isEqualTo(winner);
        }
    }
}
