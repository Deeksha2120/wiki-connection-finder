package com.example.wikiconnectionfinder.service;

import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ArticleLink;
import com.example.wikiconnectionfinder.dto.ArticleLinksResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RankingServiceTest {
    private WikipediaClient wikipediaClient;
    private GeminiRankingService geminiRankingService;
    private RankingService service;

    @BeforeEach
    void setUp() {
        wikipediaClient = mock(WikipediaClient.class);
        geminiRankingService = mock(GeminiRankingService.class);
        service = new RankingService(wikipediaClient, geminiRankingService);
        when(wikipediaClient.resolvePageIds(anyList(), any(java.util.function.BooleanSupplier.class)))
                .thenReturn(new PageResolutionResult<>(Map.of(
                        1L, new CanonicalArticle(1, "Source"),
                        2L, new CanonicalArticle(2, "Target")), true));
    }

    @Test
    void directLinkReturnsTargetWithoutGemini() {
        when(wikipediaClient.getOutgoingLinks(1)).thenReturn(new ArticleLinksResponse(
                1, "Source", List.of(new ArticleLink("Other"), new ArticleLink("Target")), false));

        var response = service.rank(1, 2);

        assertThat(response.directLink()).isTrue();
        assertThat(response.rankedCandidates()).extracting(candidate -> candidate.title())
                .containsExactly("Target");
        assertThat(response.metrics().geminiCallCount()).isZero();
        verify(geminiRankingService, never()).rank(any(), any(), anyList());
    }

    @Test
    void ranksDeduplicatedLinksAndReturnsMetrics() {
        when(wikipediaClient.getOutgoingLinks(1)).thenReturn(new ArticleLinksResponse(
                1, "Source", List.of(new ArticleLink("A"), new ArticleLink("A"), new ArticleLink("B")), true));
        when(geminiRankingService.rank(org.mockito.ArgumentMatchers.eq("Source"),
                org.mockito.ArgumentMatchers.eq("Target"), anyList()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of("B", "A"), 1, 30));

        var response = service.rank(1, 2);

        assertThat(response.rankedCandidates()).extracting(candidate -> candidate.title())
                .containsExactly("B", "A");
        assertThat(response.rankedCandidates()).extracting(candidate -> candidate.rank())
                .containsExactly(1, 2);
        assertThat(response.outgoingLinksTruncated()).isTrue();
        assertThat(response.metrics().totalCandidates()).isEqualTo(2);
        assertThat(response.metrics().geminiCallCount()).isEqualTo(1);
        assertThat(response.metrics().geminiLatencyMs()).isEqualTo(30);
        assertThat(response.metrics().totalLatencyMs()).isNotNegative();
    }
}
