package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import com.example.wikiconnectionfinder.client.ArticleLinksData;
import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.GeminiClient.LinkContext;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.TitleBatchLinksResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.client.WikipediaRequestContext;
import com.example.wikiconnectionfinder.dto.ConnectionLimitReason;
import com.example.wikiconnectionfinder.dto.ConnectionPathArticle;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.dto.ConnectionStatus;
import com.example.wikiconnectionfinder.exception.ArticleNotFoundException;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class AiGuidedConnectionService {
    private static final Logger log = LoggerFactory.getLogger(AiGuidedConnectionService.class);
    private static final int RANK_STEP = 10;
    private static final int DEPTH_PENALTY = 25;
    private static final int FALLBACK_PENALTY = 10_000;

    private final WikipediaClient wikipediaClient;
    private final GeminiRankingService geminiRankingService;
    private final ConnectionEvidenceStore evidenceStore;
    private final boolean proseLinks;
    private final int maxDepth;
    private final int maxExpandedArticles;
    private final Duration maxDuration;
    private final int maxGeminiCalls;
    private final LongSupplier nanoTime;

    @Autowired
    public AiGuidedConnectionService(WikipediaClient wikipediaClient,
            GeminiRankingService geminiRankingService, ConnectionEvidenceStore evidenceStore,
            @Value("${connection-search.max-depth:6}") int maxDepth,
            @Value("${connection-search.max-expanded-articles:100}") int maxExpandedArticles,
            @Value("${connection-search.ai-guided.max-duration:5m}") Duration maxDuration,
            @Value("${connection-search.max-gemini-calls:20}") int maxGeminiCalls,
            @Value("${connection-search.ai-guided.prose-links:true}") boolean proseLinks) {
        this(wikipediaClient, geminiRankingService, evidenceStore, maxDepth, maxExpandedArticles,
                maxDuration, maxGeminiCalls, proseLinks, System::nanoTime);
    }

    AiGuidedConnectionService(WikipediaClient wikipediaClient,
            GeminiRankingService geminiRankingService, ConnectionEvidenceStore evidenceStore, int maxDepth,
            int maxExpandedArticles, Duration maxDuration, int maxGeminiCalls, boolean proseLinks, LongSupplier nanoTime) {
        if (maxDepth < 1 || maxExpandedArticles < 1 || maxDuration.isZero()
                || maxDuration.isNegative() || maxGeminiCalls < 0) {
            throw new IllegalArgumentException("AI-guided connection search limits are invalid");
        }
        this.wikipediaClient = wikipediaClient;
        this.geminiRankingService = geminiRankingService;
        this.evidenceStore = evidenceStore;
        this.proseLinks = proseLinks;
        this.maxDepth = maxDepth;
        this.maxExpandedArticles = maxExpandedArticles;
        this.maxDuration = maxDuration;
        this.maxGeminiCalls = maxGeminiCalls;
        this.nanoTime = nanoTime;
    }

    public ConnectionResponse findConnection(long sourcePageId, long targetPageId) {
        long startedAt = nanoTime.getAsLong();
        BooleanSupplier deadlineExceeded = () -> nanoTime.getAsLong() - startedAt >= maxDuration.toNanos();
        WikipediaRequestContext context = new WikipediaRequestContext(deadlineExceeded);
        SearchMetrics metrics = new SearchMetrics();
        var rankingSession = new GeminiRankingService.Session(maxGeminiCalls, deadlineExceeded);
        String outcome = "ERROR";
        try {
            ConnectionResponse response = search(sourcePageId, targetPageId, context, deadlineExceeded,
                    metrics, rankingSession);
            outcome = response.status().name();
            return response;
        } finally {
            long elapsedMs = Math.max(0, nanoTime.getAsLong() - startedAt) / 1_000_000;
            log.debug("AI-guided metrics: outcome={}, proseLinks={}, elapsedMs={}, wikipediaRequests={}, "
                            + "geminiCalls={}, geminiLatencyMs={}, expandedArticles={}",
                    outcome, proseLinks, elapsedMs, context.totalRequests(), rankingSession.attempts(),
                    rankingSession.latencyMs(), metrics.expandedArticles);
        }
    }

    private ConnectionResponse search(long sourcePageId, long targetPageId,
            WikipediaRequestContext context, BooleanSupplier deadlineExceeded, SearchMetrics metrics,
            GeminiRankingService.Session rankingSession) {
        PageResolutionResult<Long> endpoints = wikipediaClient.resolvePageIds(
                List.of(sourcePageId, targetPageId), context);
        if (!endpoints.complete()) {
            return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.INCOMPLETE_DATA,
                    List.of(), null, metrics.expandedArticles);
        }
        CanonicalArticle source = endpoints.articles().get(sourcePageId);
        CanonicalArticle target = endpoints.articles().get(targetPageId);
        if (source == null) {
            throw new ArticleNotFoundException(sourcePageId);
        }
        if (target == null) {
            throw new ArticleNotFoundException(targetPageId);
        }
        if (source.pageId() == target.pageId()) {
            return complete(ConnectionStatus.FOUND, null,
                    List.of(pathArticle(source)), 0, 0);
        }

        PriorityQueue<QueueEntry> queue = new PriorityQueue<>(Comparator
                .comparingInt(QueueEntry::score).thenComparingLong(QueueEntry::sequence));
        Map<String, Integer> bestScores = new HashMap<>();
        Set<Long> expandedIds = new HashSet<>();
        long sequence = 0;
        queue.add(new QueueEntry(source.title(), 0, null, null, 0, sequence++));
        bestScores.put(source.title(), 0);
        boolean incomplete = false;
        boolean depthLimited = false;

        while (!queue.isEmpty()) {
            if (deadlineExceeded.getAsBoolean()) {
                return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.TIME_LIMIT,
                        List.of(), null, metrics.expandedArticles);
            }
            if (metrics.expandedArticles >= maxExpandedArticles) {
                return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.EXPANSION_LIMIT,
                        List.of(), null, metrics.expandedArticles);
            }

            QueueEntry entry = queue.remove();
            if (entry.score() != bestScores.getOrDefault(entry.title(), Integer.MAX_VALUE)) {
                continue;
            }
            if (entry.depth() >= maxDepth) {
                depthLimited = true;
                continue;
            }

            log.debug("AI-guided expansion: depth={}, title='{}', score={}, queueSize={}, expanded={}",
                    entry.depth(), entry.title(), entry.score(), queue.size(), metrics.expandedArticles);
            Expansion data = loadExpansion(entry.title(), context);
            if (proseLinks && deadlineExceeded.getAsBoolean()) {
                return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.TIME_LIMIT,
                        List.of(), null, metrics.expandedArticles);
            }
            if (data == null) {
                incomplete = true;
                continue;
            }
            incomplete |= !data.complete();
            CanonicalArticle currentArticle = data.article();
            PathNode current = new PathNode(currentArticle, entry.parent(), entry.incomingEvidence());
            if (currentArticle.pageId() == target.pageId()) {
                return found(current, metrics.expandedArticles);
            }
            if (!expandedIds.add(currentArticle.pageId())) {
                context.recordCacheHits(1);
                continue;
            }
            metrics.expandedArticles++;

            List<String> candidates = new ArrayList<>(new LinkedHashSet<>(data.titles()));
            if (candidates.remove(target.title())) {
                return found(new PathNode(target, current, data.evidence().get(target.title())), metrics.expandedArticles);
            }

            List<String> ranked = List.of();
            if (!candidates.isEmpty() && rankingSession.canAttempt()) {
                try {
                    GeminiRankingService.RankingResult ranking = geminiRankingService.rank(
                            currentArticle.title(), target.title(), candidates, rankingSession);
                    ranked = proseLinks ? ranking.titles().stream().filter(data.evidence()::containsKey).toList()
                            : ranking.titles();
                } catch (GeminiUpstreamException exception) {
                    log.warn("Gemini ranking unavailable; continuing with fallback candidates: {}",
                            exception.getMessage());
                }
            }

            Set<String> rankedSet = new HashSet<>(ranked);
            for (int rank = 0; rank < ranked.size(); rank++) {
                String title = ranked.get(rank);
                int score = entry.score() + DEPTH_PENALTY + (rank * RANK_STEP);
                sequence = enqueue(queue, bestScores, title, entry.depth() + 1,
                        current, data.evidence().get(title), score, sequence);
            }
            for (String title : candidates) {
                if (!rankedSet.contains(title)) {
                    int score = entry.score() + DEPTH_PENALTY + FALLBACK_PENALTY;
                    sequence = enqueue(queue, bestScores, title, entry.depth() + 1,
                            current, data.evidence().get(title), score, sequence);
                }
            }
        }

        if (incomplete) {
            return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.INCOMPLETE_DATA,
                    List.of(), null, metrics.expandedArticles);
        }
        if (depthLimited) {
            return complete(ConnectionStatus.LIMIT_REACHED, ConnectionLimitReason.DEPTH_LIMIT,
                    List.of(), null, metrics.expandedArticles);
        }
        return complete(ConnectionStatus.NOT_FOUND, null, List.of(), null, metrics.expandedArticles);
    }

    private Expansion loadExpansion(String title, WikipediaRequestContext context) {
        if (proseLinks) {
            var parsed = wikipediaClient.getArticleHtmlByTitle(title, context);
            if (parsed == null || !ProseLinks.isArticleTitle(parsed.article().title())) return null;
            Map<String, String> evidence = ProseLinks.extract(parsed.html());
            return new Expansion(parsed.article(), List.copyOf(evidence.keySet()), evidence, true);
        }
        TitleBatchLinksResult result = wikipediaClient.getOutgoingLinksByTitles(List.of(title), context);
        ArticleLinksData data = result.articles().get(title);
        return data == null ? null : new Expansion(data.article(), data.linkedTitles(), Map.of(),
                result.complete() && data.complete());
    }

    private long enqueue(PriorityQueue<QueueEntry> queue, Map<String, Integer> bestScores,
            String title, int depth, PathNode parent, String incomingEvidence, int score, long sequence) {
        Integer previous = bestScores.get(title);
        if (previous == null || score < previous) {
            bestScores.put(title, score);
            queue.add(new QueueEntry(title, depth, parent, incomingEvidence, score, sequence++));
        }
        return sequence;
    }

    private ConnectionResponse found(PathNode target, int expanded) {
        ArrayDeque<PathNode> nodes = new ArrayDeque<>();
        for (PathNode current = target; current != null; current = current.parent()) {
            nodes.addFirst(current);
        }
        List<ConnectionPathArticle> result = nodes.stream().map(node -> pathArticle(node.article())).toList();
        if (proseLinks) {
            List<LinkContext> contexts = new ArrayList<>();
            for (PathNode node : nodes) {
                if (node.parent() != null && node.incomingEvidence() != null) {
                    contexts.add(new LinkContext(contexts.size(), node.parent().article().title(),
                            node.article().title(), node.incomingEvidence()));
                }
            }
            if (contexts.size() == result.size() - 1) {
                evidenceStore.put(result.stream().map(ConnectionPathArticle::pageId).toList(), contexts);
            }
        }
        return complete(ConnectionStatus.FOUND, null, result, result.size() - 1, expanded);
    }

    private ConnectionPathArticle pathArticle(CanonicalArticle article) {
        return new ConnectionPathArticle(article.pageId(), article.title());
    }

    private ConnectionResponse complete(ConnectionStatus status, ConnectionLimitReason limitReason,
            List<ConnectionPathArticle> path, Integer degrees, int expanded) {
        log.debug("AI-guided completed: status={}, limitReason={}, expandedArticles={}",
                status, limitReason, expanded);
        return new ConnectionResponse(status, limitReason, path, degrees, expanded, false);
    }

    private record QueueEntry(String title, int depth, PathNode parent, String incomingEvidence, int score, long sequence) {
    }

    private record PathNode(CanonicalArticle article, PathNode parent, String incomingEvidence) {
    }

    private record Expansion(CanonicalArticle article, List<String> titles, Map<String, String> evidence, boolean complete) {
    }

    private static final class SearchMetrics {
        private int expandedArticles;
    }
}
