package com.iflytek.skillhub.service;

import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.service.DiscoveryAssignment.Scores;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Each continuation names an immutable prefix. Concurrent searches and retries can branch
 * independently. Never cache text, skill identities or eligibility. The delegate still
 * validates the current reader, query, models and live candidate order on every page.
 */
final class DiscoveryPlanHistory {
    record Prefix(String cursor, List<Scores> scores) {}
    private record Entry(long created, String mode, Prefix prefix) {}
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clock;
    private final int capacity;
    private static final long LIFETIME = Duration.ofMinutes(10).toNanos();

    DiscoveryPlanHistory() {
        this(System::nanoTime, 1024);
    }

    DiscoveryPlanHistory(LongSupplier clock, int capacity) {
        this.clock = clock;
        this.capacity = capacity;
    }

    synchronized Prefix resume(String cursor, String mode) {
        if (cursor == null) return new Prefix(null, List.of());
        expire();
        var entry = entries.get(cursor);
        if (entry == null || !entry.mode().equals(mode)) {
            throw new DomainBadRequestException("error.discovery.cursor.invalid");
        }
        return entry.prefix();
    }

    synchronized String save(String cursor, String mode, List<Scores> scores) {
        if (cursor == null) return null;
        expire();
        var bytes = new byte[32];
        random.nextBytes(bytes);
        String key = cursor.substring(0, cursor.indexOf('.') + 1) + HexFormat.of().formatHex(bytes);
        entries.put(key, new Entry(clock.getAsLong(), mode, new Prefix(cursor, List.copyOf(scores))));
        if (entries.size() > capacity) entries.pollFirstEntry();
        return key;
    }

    private void expire() {
        long now = clock.getAsLong();
        while (!entries.isEmpty() && now - entries.firstEntry().getValue().created() >= LIFETIME) {
            entries.pollFirstEntry();
        }
    }
}
