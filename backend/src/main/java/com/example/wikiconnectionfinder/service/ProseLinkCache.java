package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.function.LongSupplier;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class ProseLinkCache {
    private static final int MAX_ALIASES_PER_PAGE = 4;

    private final Map<Long, Entry> pages = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<String, Long> pageIdsByTitle = new HashMap<>();
    private final int maxArticles;
    private final long ttlNanos;
    private final LongSupplier nanoTime;

    @Autowired
    ProseLinkCache(@Value("${connection-search.ai-guided.prose-cache.max-articles:256}") int maxArticles,
            @Value("${connection-search.ai-guided.prose-cache.ttl:30m}") Duration ttl) {
        this(maxArticles, ttl, System::nanoTime);
    }

    ProseLinkCache(int maxArticles, Duration ttl, LongSupplier nanoTime) {
        if (maxArticles < 1 || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Prose cache capacity and TTL must be positive");
        }
        this.maxArticles = maxArticles;
        this.ttlNanos = ttl.toNanos();
        this.nanoTime = nanoTime;
    }

    synchronized ProseArticle get(String title) {
        Long pageId = pageIdsByTitle.get(title);
        Entry entry = pageId == null ? null : liveEntry(pageId);
        return entry == null ? null : entry.data();
    }

    synchronized ProseArticle get(CanonicalArticle article) {
        Entry entry = liveEntry(article.pageId());
        if (entry == null) return null;
        if (!entry.data().article().equals(article)) {
            remove(article.pageId());
            return null;
        }
        return entry.data();
    }

    synchronized void put(String requestedTitle, ProseArticle data) {
        long pageId = data.article().pageId();
        String title = data.article().title();
        Entry entry = liveEntry(pageId);
        if (entry == null || !entry.data().article().equals(data.article())) {
            remove(pageId);
            entry = new Entry(data, nanoTime.getAsLong(), new LinkedHashSet<>());
            pages.put(pageId, entry);
        }
        pageIdsByTitle.put(title, pageId);
        if (!requestedTitle.equals(title)) {
            entry.aliases().add(requestedTitle);
            if (entry.aliases().size() > MAX_ALIASES_PER_PAGE) {
                pageIdsByTitle.remove(entry.aliases().removeFirst(), pageId);
            }
            pageIdsByTitle.put(requestedTitle, pageId);
        }
        if (pages.size() > maxArticles) {
            remove(pages.keySet().iterator().next());
        }
    }

    private Entry liveEntry(long pageId) {
        Entry entry = pages.get(pageId);
        if (entry != null && nanoTime.getAsLong() - entry.createdAt() >= ttlNanos) {
            remove(pageId);
            return null;
        }
        return entry;
    }

    private void remove(long pageId) {
        Entry entry = pages.remove(pageId);
        if (entry != null) {
            pageIdsByTitle.remove(entry.data().article().title(), pageId);
            for (String alias : entry.aliases()) {
                pageIdsByTitle.remove(alias, pageId);
            }
        }
    }

    record ProseArticle(CanonicalArticle article, Map<String, String> evidence) {
        ProseArticle {
            evidence = Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
        }
    }

    private record Entry(ProseArticle data, long createdAt, LinkedHashSet<String> aliases) {
    }
}
