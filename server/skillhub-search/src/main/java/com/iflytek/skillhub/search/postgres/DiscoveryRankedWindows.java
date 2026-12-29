package com.iflytek.skillhub.search.postgres;

import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;

/** Pin only version IDs for a short continuation. Never cache text, evidence, or access decisions. */
final class DiscoveryRankedWindows {
    private record Window(long created, List<Long> ids) {}

    private final LinkedHashMap<String, Window> windows = new LinkedHashMap<>();
    private final LongSupplier clock;
    private final long lifetime;
    private final int capacity;

    DiscoveryRankedWindows() {
        this(System::nanoTime, Duration.ofMinutes(5), 1024);
    }

    DiscoveryRankedWindows(LongSupplier clock, Duration lifetime, int capacity) {
        this.clock = clock;
        this.lifetime = lifetime.toNanos();
        this.capacity = capacity;
    }

    synchronized void remember(String fingerprint, List<Object[]> ranked) {
        var ids = ranked.stream().map(DiscoveryRankedWindows::version).toList();
        windows.putLast(fingerprint, new Window(clock.getAsLong(), ids));
        if (windows.size() > capacity) windows.pollFirstEntry();
    }

    /** A cache miss uses the stateless path, which must reproduce the original fingerprint. */
    List<Object[]> restore(String fingerprint, List<Object[]> fresh) {
        Window window;
        synchronized (this) {
            window = windows.get(fingerprint);
            if (window == null) return null;
            if (clock.getAsLong() - window.created() >= lifetime) {
                windows.remove(fingerprint);
                return null;
            }
        }
        // A new inference may shuffle scores. Accept only the identical set of freshly eligible versions.
        if (fresh.size() != window.ids().size()) throw invalidCursor();
        var current = new HashMap<Long, Object[]>();
        for (var row : fresh) current.put(version(row), row);
        var result = new ArrayList<Object[]>(fresh.size());
        for (Long id : window.ids()) {
            Object[] row = current.remove(id);
            if (row == null) throw invalidCursor();
            result.add(row);
        }
        return result;
    }

    private static long version(Object[] row) {
        return ((Number) row[0]).longValue();
    }

    private static DomainBadRequestException invalidCursor() {
        return new DomainBadRequestException("error.discovery.cursor.invalid");
    }
}
