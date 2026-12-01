package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.GeminiClient.LinkContext;
import org.springframework.stereotype.Component;

@Component
class ConnectionEvidenceStore {
    private static final int MAX_PATHS = 128;
    private static final long TTL_NANOS = Duration.ofMinutes(5).toNanos();
    private final Map<List<Long>, Entry> paths = new LinkedHashMap<>();

    synchronized void put(List<Long> ids, List<LinkContext> contexts) {
        paths.remove(ids);
        paths.put(List.copyOf(ids), new Entry(List.copyOf(contexts), System.nanoTime()));
        if (paths.size() > MAX_PATHS) paths.remove(paths.keySet().iterator().next());
    }

    synchronized List<LinkContext> get(List<Long> ids) {
        Entry entry = paths.get(ids);
        if (entry == null) return List.of();
        if (System.nanoTime() - entry.createdAt() >= TTL_NANOS) {
            paths.remove(ids);
            return List.of();
        }
        return entry.contexts();
    }

    private record Entry(List<LinkContext> contexts, long createdAt) {
    }
}
