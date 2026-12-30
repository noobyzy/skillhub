package com.iflytek.skillhub.search.postgres;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Stable query inputs for repeated reads on one discovery instance. The plan and vector
 * caches have independent capacity and contain only derived query data. Each request still runs the live eligibility, ranking and projection queries.
 */
final class DiscoveryQueryVectorCache {
    private record Entry(long created, List<String> values, int characters) {}

    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    private final LongSupplier clock;
    private final long lifetime;
    private final int maxEntries;
    private final int maxCharacters;
    private int characters;

    DiscoveryQueryVectorCache() {
        this(System::nanoTime, Duration.ofMinutes(10), 512, 8 * 1024 * 1024);
    }

    DiscoveryQueryVectorCache(LongSupplier clock, Duration lifetime, int maxEntries, int maxCharacters) {
        this.clock = clock;
        this.lifetime = lifetime.toNanos();
        this.maxEntries = maxEntries;
        this.maxCharacters = maxCharacters;
    }

    List<String> get(String generation, String reader, String task, Supplier<List<String>> load) {
        if (reader == null) return load.get();
        String key = digest(generation, reader, task);
        synchronized (this) {
            expire();
            var cached = entries.get(key);
            if (cached != null) return cached.values();
        }
        // Do not block unrelated searches while the model is running. If two first pages
        // arrive together, both must use the first successfully published inputs.
        var values = List.copyOf(load.get());
        int size = values.stream().mapToInt(String::length).sum();
        synchronized (this) {
            expire();
            var cached = entries.get(key);
            if (cached != null) return cached.values();
            if (size > maxCharacters || values.isEmpty()) return values;
            entries.put(key, new Entry(clock.getAsLong(), values, size));
            characters += size;
            while (entries.size() > maxEntries || characters > maxCharacters) evictOldest();
            return values;
        }
    }

    synchronized void expire() {
        long now = clock.getAsLong();
        while (!entries.isEmpty() && now - entries.firstEntry().getValue().created() >= lifetime) evictOldest();
    }

    private void evictOldest() {
        characters -= entries.pollFirstEntry().getValue().characters();
    }

    private static String digest(String... fields) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            for (String field : fields) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                hash.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));
                hash.update((byte) ':');
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
