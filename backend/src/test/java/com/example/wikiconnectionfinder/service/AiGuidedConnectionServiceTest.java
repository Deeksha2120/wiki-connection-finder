package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.ArticleLinksData;
import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.TitleBatchLinksResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.client.WikipediaRequestContext;
import com.example.wikiconnectionfinder.dto.ConnectionLimitReason;
import com.example.wikiconnectionfinder.dto.ConnectionStatus;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiGuidedConnectionServiceTest {
    @Mock
    private WikipediaClient wikipediaClient;
    @Mock
    private GeminiRankingService rankingService;

    private final Map<String, ArticleLinksData> graph = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        when(wikipediaClient.resolvePageIds(anyList(), any(WikipediaRequestContext.class)))
                .thenReturn(new PageResolutionResult<>(Map.of(
                        1L, article(1, "Source"), 2L, article(2, "Target")), true));
        org.mockito.Mockito.lenient().when(wikipediaClient.getOutgoingLinksByTitles(
                        anyList(), any(WikipediaRequestContext.class)))
                .thenAnswer(invocation -> {
                    String title = ((List<String>) invocation.getArgument(0)).getFirst();
                    ArticleLinksData data = graph.get(title);
                    return new TitleBatchLinksResult(
                            data == null ? Map.of() : Map.of(title, data), data != null);
                });
    }

    @Test
    void directLinkDoesNotCallGemini() {
        graph.put("Source", links(1, "Source", List.of("Target")));

        var response = service(6, 100, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(response.path()).extracting(item -> item.pageId()).containsExactly(1L, 2L);
        assertThat(response.shortestPathGuaranteed()).isFalse();
        verify(rankingService, never()).rank(any(), any(), anyList(), any());
    }

    @Test
    void exploresGeminiRankedCandidateBeforeEarlierUnrankedCandidate() {
        graph.put("Source", links(1, "Source", List.of("Distractor", "Bridge")));
        graph.put("Bridge", links(3, "Bridge", List.of("Target")));
        graph.put("Distractor", links(4, "Distractor", List.of()));
        when(rankingService.rank(eq("Source"), eq("Target"), eq(List.of("Distractor", "Bridge")), any()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of("Bridge"), 1, 5));

        var response = service(6, 2, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(response.path()).extracting(item -> item.title())
                .containsExactly("Source", "Bridge", "Target");
        assertThat(response.expandedArticles()).isEqualTo(2);
    }

    @Test
    void geminiFailureFallsBackToRealOutgoingLinks() {
        graph.put("Source", links(1, "Source", List.of("Bridge")));
        graph.put("Bridge", links(3, "Bridge", List.of("Target")));
        when(rankingService.rank(any(), any(), anyList(), any()))
                .thenThrow(new GeminiUpstreamException("unavailable", HttpStatus.SERVICE_UNAVAILABLE));

        var response = service(6, 10, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(response.path()).extracting(item -> item.title())
                .containsExactly("Source", "Bridge", "Target");
    }

    @Test
    void respectsDepthLimit() {
        graph.put("Source", links(1, "Source", List.of("Bridge")));
        when(rankingService.rank(any(), any(), anyList(), any()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of("Bridge"), 1, 1));

        var response = service(1, 10, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.LIMIT_REACHED);
        assertThat(response.limitReason()).isEqualTo(ConnectionLimitReason.DEPTH_LIMIT);
    }

    private AiGuidedConnectionService service(int depth, int expanded, int geminiCalls) {
        return new AiGuidedConnectionService(wikipediaClient, rankingService, depth, expanded,
                Duration.ofSeconds(30), geminiCalls, System::nanoTime);
    }

    private CanonicalArticle article(long id, String title) {
        return new CanonicalArticle(id, title);
    }

    private ArticleLinksData links(long id, String title, List<String> links) {
        return new ArticleLinksData(article(id, title), links, true);
    }
}
