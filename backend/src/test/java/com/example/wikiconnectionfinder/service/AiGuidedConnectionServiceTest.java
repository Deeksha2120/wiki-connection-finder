package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.example.wikiconnectionfinder.client.ArticleLinksData;
import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.GeminiClient.LinkContext;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.ParsedArticle;
import com.example.wikiconnectionfinder.client.TitleBatchLinksResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.client.WikipediaRequestContext;
import com.example.wikiconnectionfinder.dto.ArticleExplored;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiGuidedConnectionServiceTest {
    @Mock
    private WikipediaClient wikipediaClient;
    @Mock
    private GeminiRankingService rankingService;

    private final Map<String, ArticleLinksData> graph = new LinkedHashMap<>();
    private final ConnectionEvidenceStore evidenceStore = new ConnectionEvidenceStore();
    private final ProseLinkCache proseLinkCache = new ProseLinkCache(256, Duration.ofMinutes(30));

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
    void followsTopFiveRoutesBeforeWideningToLowerRankedCandidates() {
        List<String> ranked = addSixRankedCandidates();
        graph.put(ranked.get(4), links(7, ranked.get(4), List.of("Bridge")));
        graph.put("Bridge", links(9, "Bridge", List.of("Target")));
        when(rankingService.rank(eq(ranked.get(4)), eq("Target"), eq(List.of("Bridge")), any()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of("Bridge"), 1, 5));

        var response = service(6, 7, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(response.path()).extracting(item -> item.title())
                .containsExactly("Source", ranked.get(4), "Bridge", "Target");
        verify(wikipediaClient, never()).getOutgoingLinksByTitles(eq(List.of(ranked.get(5))), any());
    }

    @Test
    void widensToRemainingRankedCandidatesBeforeUnrankedLinks() {
        List<String> ranked = addSixRankedCandidates();
        graph.put(ranked.get(5), links(8, ranked.get(5), List.of("Target")));

        var response = service(6, 7, 20).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(response.path()).extracting(item -> item.title())
                .containsExactly("Source", ranked.get(5), "Target");
        verify(wikipediaClient, never()).getOutgoingLinksByTitles(eq(List.of("Unranked")), any());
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

    @Test
    void filtersNavigationBeforeTargetCheckAndGeminiRanking() {
        when(wikipediaClient.getArticleHtmlByTitle(eq("Source"), any())).thenReturn(new ParsedArticle(
                article(1, "Source"), """
                <div class='navbox'><p>The navigation box links to <a href='/wiki/Target'>Target</a>.</p></div>
                <table><tr><td><p>Another template links to <a href='/wiki/Noise'>Noise</a>.</p></td></tr></table>
                <p>Source describes <a href='/wiki/Bridge_alias'>Bridge</a> in its introduction.</p>
                <p>See <a href='/wiki/Category:Topics'>Topics</a> for another index.</p>
                <p>A missing article called <a class='new' href='/wiki/Missing'>Missing</a> is not a candidate.</p>
                """));
        when(rankingService.rank(eq("Source"), eq("Target"), eq(List.of("Bridge alias")), any()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of("Bridge alias"), 1, 5));
        when(wikipediaClient.getArticleHtmlByTitle(eq("Bridge alias"), any())).thenReturn(new ParsedArticle(
                article(3, "Bridge"), "<p>The Bridge relies on <a href='./Target'>Target</a> in its design.</p>"));

        List<ArticleExplored> explored = new ArrayList<>();
        var response = service(6, 10, 5, true).findConnection(1, 2, explored::add);
        evidenceStore.put(List.of(1L, 3L, 2L), List.of());
        var warmResponse = service(6, 10, 5, true).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.FOUND);
        assertThat(warmResponse).isEqualTo(response);
        assertThat(response.path()).extracting(item -> item.pageId()).containsExactly(1L, 3L, 2L);
        assertThat(explored).containsExactly(new ArticleExplored("Source", 1), new ArticleExplored("Bridge", 2));
        assertThat(evidenceStore.get(List.of(1L, 3L, 2L))).containsExactly(
                new LinkContext(0, "Source", "Bridge", "Source describes Bridge in its introduction."),
                new LinkContext(1, "Bridge", "Target", "The Bridge relies on Target in its design."));
        verify(wikipediaClient, never()).getOutgoingLinksByTitles(anyList(), any(WikipediaRequestContext.class));
        verify(wikipediaClient, never()).getArticleHtmlByTitle(eq("Target"), any());
        verify(wikipediaClient).getArticleHtmlByTitle(eq("Source"), any());
        verify(wikipediaClient).getArticleHtmlByTitle(eq("Bridge alias"), any());
    }

    @Test
    void rejectsNavigationOnlyWithoutCallingGeminiOrLegacySearch() {
        when(wikipediaClient.getArticleHtmlByTitle(eq("Source"), any())).thenReturn(new ParsedArticle(
                article(1, "Source"), "<nav><p>Related articles include <a href='/wiki/Target'>Target</a>.</p></nav>"));

        var response = service(6, 10, 5, true).findConnection(1, 2);

        assertThat(response.status()).isEqualTo(ConnectionStatus.NOT_FOUND);
        verify(rankingService, never()).rank(any(), any(), anyList(), any());
        verify(wikipediaClient, never()).getOutgoingLinksByTitles(anyList(), any(WikipediaRequestContext.class));
    }

    @Test
    void acceptsAProseDirectLinkWithoutRanking() {
        when(wikipediaClient.getArticleHtmlByTitle(eq("Source"), any())).thenReturn(new ParsedArticle(
                article(1, "Source"), "<p>Source was influenced by <a href='/wiki/Target'>Target</a> from the start.</p>"));

        var response = service(6, 10, 5, true).findConnection(1, 2);

        assertThat(response.degrees()).isEqualTo(1);
        assertThat(evidenceStore.get(List.of(1L, 2L))).hasSize(1);
        verify(rankingService, never()).rank(any(), any(), anyList(), any());
    }

    @Test
    void fetchesAgainAfterMissingHtml() {
        when(wikipediaClient.getArticleHtmlByTitle(eq("Source"), any())).thenReturn(null,
                new ParsedArticle(article(1, "Source"),
                        "<p>Source was influenced by <a href='/wiki/Target'>Target</a> from the start.</p>"));
        var service = service(6, 10, 5, true);

        assertThat(service.findConnection(1, 2).limitReason()).isEqualTo(ConnectionLimitReason.INCOMPLETE_DATA);
        assertThat(service.findConnection(1, 2).status()).isEqualTo(ConnectionStatus.FOUND);
        verify(wikipediaClient, times(2)).getArticleHtmlByTitle(eq("Source"), any());
    }

    @Test
    void fiveMinuteBudgetAllowsExpansionAfterThreeMinutesAndStopsAtDeadline() {
        AtomicLong clock = new AtomicLong();
        when(wikipediaClient.getArticleHtmlByTitle(eq("Source"), any())).thenAnswer(invocation -> {
            clock.set(Duration.ofMinutes(3).toNanos());
            return new ParsedArticle(article(1, "Source"),
                    "<p>Source follows <a href='/wiki/Bridge'>Bridge</a> in its original design.</p>");
        });
        when(wikipediaClient.getArticleHtmlByTitle(eq("Bridge"), any())).thenAnswer(invocation -> {
            clock.set(Duration.ofMinutes(5).toNanos());
            return new ParsedArticle(article(3, "Bridge"), "<p>Bridge has no outgoing links.</p>");
        });
        when(rankingService.rank(eq("Source"), eq("Target"), eq(List.of("Bridge")), any()))
                .thenReturn(new GeminiRankingService.RankingResult(List.of(), 0, 0));
        var service = new AiGuidedConnectionService(wikipediaClient, rankingService, evidenceStore, proseLinkCache,
                6, 100, Duration.ofMinutes(5), 0, true, clock::get);

        var result = service.findConnection(1, 2);

        assertThat(result.status()).isEqualTo(ConnectionStatus.LIMIT_REACHED);
        assertThat(result.limitReason()).isEqualTo(ConnectionLimitReason.TIME_LIMIT);
        assertThat(result.expandedArticles()).isEqualTo(1);
        verify(wikipediaClient).getArticleHtmlByTitle(eq("Bridge"), any());
    }

    private AiGuidedConnectionService service(int depth, int expanded, int geminiCalls) {
        return service(depth, expanded, geminiCalls, false);
    }

    private List<String> addSixRankedCandidates() {
        List<String> ranked = List.of("First", "Second", "Third", "Fourth", "Fifth", "Sixth");
        graph.put("Source", links(1, "Source", List.of(
                "Unranked", "First", "Second", "Third", "Fourth", "Fifth", "Sixth")));
        for (int i = 0; i < ranked.size(); i++) {
            graph.put(ranked.get(i), links(i + 3, ranked.get(i), List.of()));
        }
        when(rankingService.rank(eq("Source"), eq("Target"), eq(graph.get("Source").linkedTitles()), any()))
                .thenReturn(new GeminiRankingService.RankingResult(ranked, 1, 5));
        return ranked;
    }

    private AiGuidedConnectionService service(int depth, int expanded, int geminiCalls, boolean proseLinks) {
        return new AiGuidedConnectionService(wikipediaClient, rankingService, evidenceStore, proseLinkCache, depth, expanded,
                Duration.ofSeconds(30), geminiCalls, proseLinks, System::nanoTime);
    }

    private CanonicalArticle article(long id, String title) {
        return new CanonicalArticle(id, title);
    }

    private ArticleLinksData links(long id, String title, List<String> links) {
        return new ArticleLinksData(article(id, title), links, true);
    }
}
