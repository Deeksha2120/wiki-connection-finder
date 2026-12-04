package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.GeminiClient.LinkContext;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse.Edge;
import com.example.wikiconnectionfinder.exception.ArticleNotFoundException;
import com.example.wikiconnectionfinder.exception.InvalidRequestException;
import com.example.wikiconnectionfinder.exception.WikipediaUpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ConnectionExplanationService {
    private static final Logger log = LoggerFactory.getLogger(ConnectionExplanationService.class);
    private static final String UNAVAILABLE = "No explanatory context was found for this hop.";
    private static final int MAX_EVIDENCE_WORDS = 100;
    private static final int MAX_CACHED_EXPLANATIONS = 256;
    private static final long CACHE_TTL_NANOS = Duration.ofHours(24).toNanos();
    private static final Pattern WORD = Pattern.compile("(?U)\\S+");

    private final WikipediaClient wikipediaClient;
    private final GeminiRankingService gemini;
    private final ConnectionEvidenceStore evidenceStore;
    private final int maxPathArticles;
    private final LinkedHashMap<ExplanationKey, CachedExplanation> explanationCache =
            new LinkedHashMap<>(16, 0.75f, true);

    public ConnectionExplanationService(WikipediaClient wikipediaClient, GeminiRankingService gemini,
            ConnectionEvidenceStore evidenceStore,
            @Value("${connection-search.max-depth:6}") int maxDepth) {
        this.wikipediaClient = wikipediaClient;
        this.gemini = gemini;
        this.evidenceStore = evidenceStore;
        this.maxPathArticles = Math.min(49, maxDepth) + 1;
    }

    public ConnectionExplanationsResponse explain(List<Long> pageIds) {
        if (pageIds == null || pageIds.isEmpty() || pageIds.size() > maxPathArticles
                || pageIds.stream().anyMatch(id -> id == null || id < 1)) {
            throw new InvalidRequestException("pageIds must contain between 1 and " + maxPathArticles
                    + " positive page IDs in path order");
        }
        if (pageIds.size() == 1) return new ConnectionExplanationsResponse(List.of());
        List<LinkContext> stored = evidenceStore.get(pageIds);
        if (!stored.isEmpty()) return explainEdges(pageIds, stored);

        var resolution = wikipediaClient.resolvePageIds(pageIds.stream().distinct().toList(), () -> false);
        if (!resolution.complete()) {
            throw new WikipediaUpstreamException("Wikipedia returned incomplete path article information");
        }
        List<CanonicalArticle> articles = pageIds.stream().map(id -> {
            CanonicalArticle article = resolution.articles().get(id);
            if (article == null) throw new ArticleNotFoundException(id);
            return article;
        }).toList();

        List<LinkContext> contexts = new ArrayList<>();
        for (int index = 0; index < articles.size() - 1; index++) {
            CanonicalArticle from = articles.get(index);
            CanonicalArticle to = articles.get(index + 1);
            String excerpt = findExcerpt(from, to);
            if (excerpt != null) contexts.add(new LinkContext(index, from.title(), to.title(), excerpt));
        }

        return explainEdges(articles.stream().map(CanonicalArticle::pageId).toList(), contexts);
    }

    private ConnectionExplanationsResponse explainEdges(List<Long> pageIds, List<LinkContext> contexts) {
        Map<Integer, String> explanations = new HashMap<>();
        Map<Integer, ExplanationKey> missingKeys = new HashMap<>();
        List<LinkContext> missingContexts = new ArrayList<>();
        String[] excerpts = new String[pageIds.size() - 1];
        for (LinkContext context : contexts) {
            int index = context.edgeIndex();
            excerpts[index] = shortenEvidence(context.excerpt());
            var key = new ExplanationKey(pageIds.get(index), pageIds.get(index + 1), context.fromTitle(),
                    context.toTitle(), context.excerpt());
            String cached = cachedExplanation(key);
            if (cached == null) {
                missingKeys.put(index, key);
                missingContexts.add(context);
            } else {
                explanations.put(index, cached);
            }
        }
        log.debug("Connection explanations: cacheHits={}, uncachedEdges={}",
                explanations.size(), missingContexts.size());
        if (!missingContexts.isEmpty()) {
            gemini.explain(missingContexts).forEach((index, explanation) -> {
                ExplanationKey key = missingKeys.get(index);
                if (key != null && explanation != null && !explanation.isBlank()) {
                    cacheExplanation(key, explanation);
                    explanations.put(index, explanation);
                }
            });
        }
        List<Edge> edges = new ArrayList<>();
        for (int index = 0; index < excerpts.length; index++) {
            long from = pageIds.get(index);
            long to = pageIds.get(index + 1);
            String evidence = excerpts[index];
            String text = evidence == null ? UNAVAILABLE : explanations.get(index);
            edges.add(new Edge(from, to, text, evidence, "https://en.wikipedia.org/?curid=" + from));
        }
        return new ConnectionExplanationsResponse(List.copyOf(edges));
    }

    private synchronized String cachedExplanation(ExplanationKey key) {
        CachedExplanation entry = explanationCache.get(key);
        if (entry == null) return null;
        if (System.nanoTime() - entry.createdAt() >= CACHE_TTL_NANOS) {
            explanationCache.remove(key);
            return null;
        }
        return entry.text();
    }

    private synchronized void cacheExplanation(ExplanationKey key, String text) {
        explanationCache.put(key, new CachedExplanation(text, System.nanoTime()));
        if (explanationCache.size() > MAX_CACHED_EXPLANATIONS) explanationCache.pollFirstEntry();
    }

    private record ExplanationKey(long from, long to, String fromTitle, String toTitle, String excerpt) {
    }

    private record CachedExplanation(String text, long createdAt) {
    }

    private String shortenEvidence(String excerpt) {
        var words = WORD.matcher(excerpt);
        for (int count = 0; count < MAX_EVIDENCE_WORDS; count++) {
            if (!words.find()) return excerpt;
        }
        int end = words.end();
        return words.find() ? excerpt.substring(0, end) + "…" : excerpt;
    }

    private String findExcerpt(CanonicalArticle from, CanonicalArticle to) {
        try {
            return ProseLinks.extract(wikipediaClient.getArticleHtml(from.pageId())).get(to.title());
        } catch (WikipediaUpstreamException exception) {
            log.warn("Wikipedia link context unavailable for pageId={}", from.pageId());
            return null;
        }
    }
}
