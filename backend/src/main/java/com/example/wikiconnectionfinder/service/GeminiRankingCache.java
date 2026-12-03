package com.example.wikiconnectionfinder.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.LongSupplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class GeminiRankingCache {
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final int maxEntries;
    private final long ttlNanos;
    private final LongSupplier nanoTime;

    @Autowired
    GeminiRankingCache(@Value("${gemini.ranking-cache.max-entries:256}") int maxEntries,
            @Value("${gemini.ranking-cache.ttl:24h}") Duration ttl) {
        this(maxEntries, ttl, System::nanoTime);
    }

    GeminiRankingCache(int maxEntries, Duration ttl, LongSupplier nanoTime) {
        if (maxEntries < 0 || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Gemini ranking cache capacity or TTL is invalid");
        }
        this.maxEntries = maxEntries;
        this.ttlNanos = ttl.toNanos();
        this.nanoTime = nanoTime;
    }

    static Key key(String currentTitle, String targetTitle, List<String> candidates) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
        // Keep candidate order significant without retaining the entire input list.
        ByteBuffer length = ByteBuffer.allocate(Integer.BYTES);
        for (String candidate : candidates) {
            byte[] title = candidate.getBytes(StandardCharsets.UTF_8);
            length.putInt(0, title.length);
            digest.update(length.array());
            digest.update(title);
        }
        return new Key(currentTitle, targetTitle, HexFormat.of().formatHex(digest.digest()));
    }

    synchronized List<String> get(Key key) {
        Entry entry = entries.get(key);
        if (entry == null) return null;
        if (nanoTime.getAsLong() - entry.createdAt() >= ttlNanos) {
            entries.remove(key);
            return null;
        }
        return entry.titles();
    }

    synchronized void put(Key key, List<String> titles) {
        if (maxEntries == 0 || titles.isEmpty()) return;
        entries.put(key, new Entry(List.copyOf(titles), nanoTime.getAsLong()));
        if (entries.size() > maxEntries) entries.pollFirstEntry();
    }

    record Key(String currentTitle, String targetTitle, String candidateFingerprint) {}

    private record Entry(List<String> titles, long createdAt) {}
}
