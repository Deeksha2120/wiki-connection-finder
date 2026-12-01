package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.service.ProseLinkCache.ProseArticle;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProseLinkCacheTest {
    private final AtomicLong clock = new AtomicLong();
    private final Duration ttl = Duration.ofMinutes(30);
    private final ProseLinkCache cache = new ProseLinkCache(2, ttl, clock::get);

    @Test
    void resolvesAliasesToOneArticleAndPreservesLinkOrder() {
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("Second", "Second excerpt");
        evidence.put("First", "First excerpt");
        var page = new ProseArticle(new CanonicalArticle(1, "Canonical"), evidence);
        cache.put("Alias", page);
        cache.put("Other alias", page);
        evidence.clear();

        assertThat(cache.get("Alias")).isSameAs(cache.get("Other alias")).isSameAs(cache.get(page.article()));
        assertThat(cache.get("Canonical").evidence().keySet()).containsExactly("Second", "First");
    }

    @Test
    void expiresArticleAndAliasesEvenAfterRecentReads() {
        var page = page(1, "Canonical");
        cache.put("Alias", page);
        clock.set(ttl.toNanos() - 1);
        assertThat(cache.get("Alias")).isSameAs(page);

        clock.incrementAndGet();
        assertThat(cache.get("Alias")).isNull();
        assertThat(cache.get("Canonical")).isNull();
        assertThat(cache.get(page.article())).isNull();
    }

    @Test
    void evictsLeastRecentlyUsedArticleAndItsAliases() {
        var first = page(1, "First");
        cache.put("First alias", first);
        cache.put("Second alias", page(2, "Second"));
        assertThat(cache.get("First alias")).isSameAs(first);
        cache.put("Third", page(3, "Third"));

        assertThat(cache.get("First")).isSameAs(first);
        assertThat(cache.get("Second")).isNull();
        assertThat(cache.get("Second alias")).isNull();
        assertThat(cache.get("Third")).isNotNull();
    }

    @Test
    void invalidatesOldAliasesWhenFreshCanonicalTitleDiffers() {
        cache.put("Alias", page(1, "Old title"));
        assertThat(cache.get(new CanonicalArticle(1, "New title"))).isNull();
        assertThat(cache.get("Alias")).isNull();
        assertThat(cache.get("Old title")).isNull();
    }

    private ProseArticle page(long pageId, String title) {
        return new ProseArticle(new CanonicalArticle(pageId, title), Map.of());
    }
}
