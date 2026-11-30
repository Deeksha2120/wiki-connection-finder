package com.example.wikiconnectionfinder.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ArticleLinksResponse;
import com.example.wikiconnectionfinder.dto.RankedCandidate;
import com.example.wikiconnectionfinder.dto.RankingMetrics;
import com.example.wikiconnectionfinder.dto.RankingResponse;
import com.example.wikiconnectionfinder.exception.ArticleNotFoundException;
import com.example.wikiconnectionfinder.exception.WikipediaUpstreamException;
import org.springframework.stereotype.Service;

@Service
public class RankingService {
    private final WikipediaClient wikipediaClient;
    private final GeminiRankingService geminiRankingService;

    public RankingService(WikipediaClient wikipediaClient, GeminiRankingService geminiRankingService) {
        this.wikipediaClient = wikipediaClient;
        this.geminiRankingService = geminiRankingService;
    }

    public RankingResponse rank(long sourcePageId, long targetPageId) {
        long startedAt = System.nanoTime();
        PageResolutionResult<Long> endpoints = wikipediaClient.resolvePageIds(
                List.of(sourcePageId, targetPageId), () -> false);
        if (!endpoints.complete()) {
            throw new WikipediaUpstreamException("Wikipedia returned incomplete article information");
        }
        CanonicalArticle source = endpoints.articles().get(sourcePageId);
        CanonicalArticle target = endpoints.articles().get(targetPageId);
        if (source == null) {
            throw new ArticleNotFoundException(sourcePageId);
        }
        if (target == null) {
            throw new ArticleNotFoundException(targetPageId);
        }

        ArticleLinksResponse outgoing = wikipediaClient.getOutgoingLinks(source.pageId());
        List<String> candidates = new ArrayList<>(new LinkedHashSet<>(
                outgoing.links().stream().map(link -> link.title()).toList()));
        boolean directLink = candidates.contains(target.title());
        // Candidate shuffling is intentionally disabled while ranking stability is evaluated.
        GeminiRankingService.RankingResult ranking = directLink
                ? new GeminiRankingService.RankingResult(List.of(target.title()), 0, 0)
                : geminiRankingService.rank(source.title(), target.title(), candidates);
        List<RankedCandidate> rankedCandidates = java.util.stream.IntStream.range(0, ranking.titles().size())
                .mapToObj(index -> new RankedCandidate(index + 1, ranking.titles().get(index)))
                .toList();
        long totalLatencyMs = (System.nanoTime() - startedAt) / 1_000_000;
        return new RankingResponse(source.pageId(), source.title(), target.pageId(), target.title(),
                directLink, rankedCandidates, outgoing.truncated(),
                new RankingMetrics(candidates.size(), ranking.geminiCallCount(),
                        ranking.geminiLatencyMs(), totalLatencyMs));
    }
}
