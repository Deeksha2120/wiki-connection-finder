package com.example.wikiconnectionfinder.service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.example.wikiconnectionfinder.client.CanonicalArticle;
import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiClient.LinkContext;
import com.example.wikiconnectionfinder.client.PageResolutionResult;
import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse.Edge;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConnectionExplanationServiceTest {
    private final WikipediaClient wiki = mock(WikipediaClient.class);
    private final GeminiClient gemini = mock(GeminiClient.class);
    private final ConnectionEvidenceStore evidenceStore = new ConnectionEvidenceStore();
    private final ConnectionExplanationService service = new ConnectionExplanationService(wiki,
            new GeminiRankingService(gemini, "ranking", "primary,backup,third", 15, 5,
                    new GeminiRankingCache(0, Duration.ofHours(24))), evidenceStore, 6);

    @Test
    void reusesEvidenceFromProseSearchWithoutFetchingWikipediaAgain() {
        var context = new LinkContext(0, "Alpha", "Beta", "Alpha used Beta in its original design.");
        evidenceStore.put(List.of(1L, 2L), List.of(context));
        when(gemini.explain("primary", List.of(context))).thenReturn(Map.of(0, "Alpha used Beta."));

        assertThat(service.explain(List.of(1L, 2L)).explanations()).containsExactly(
                new Edge(1, 2, "Alpha used Beta.", context.excerpt(), "https://en.wikipedia.org/?curid=1"));
        verifyNoInteractions(wiki);
    }

    @Test
    void reusesAnEdgeAtADifferentPathPositionAndOnlySendsMissingEdges() {
        var shared = new LinkContext(0, "Alpha", "Beta", "Alpha used Beta in its original design.");
        var earlier = new LinkContext(0, "Gamma", "Alpha", "Gamma was an early influence on Alpha.");
        evidenceStore.put(List.of(1L, 2L), List.of(shared));
        evidenceStore.put(List.of(3L, 1L, 2L), List.of(earlier,
                new LinkContext(1, shared.fromTitle(), shared.toTitle(), shared.excerpt())));
        when(gemini.explain("primary", List.of(shared))).thenReturn(Map.of(0, "Alpha used Beta."));
        when(gemini.explain("primary", List.of(earlier))).thenReturn(Map.of(0, "Gamma influenced Alpha."));

        service.explain(List.of(1L, 2L));
        assertThat(service.explain(List.of(3L, 1L, 2L)).explanations()).extracting(Edge::explanation)
                .containsExactly("Gamma influenced Alpha.", "Alpha used Beta.");
        service.explain(List.of(3L, 1L, 2L));
        verify(gemini).explain("primary", List.of(shared));
        verify(gemini).explain("primary", List.of(earlier));
        verifyNoInteractions(wiki);
    }

    @Test
    void regeneratesAnExplanationWhenTheExcerptChanges() {
        List<Long> ids = List.of(1L, 2L);
        var first = new LinkContext(0, "Alpha", "Beta", "Alpha used Beta in its original design.");
        var changed = new LinkContext(0, "Alpha", "Beta", "Alpha later replaced Beta with Gamma.");
        evidenceStore.put(ids, List.of(first));
        when(gemini.explain("primary", List.of(first))).thenReturn(Map.of(0, "Alpha used Beta."));
        when(gemini.explain("primary", List.of(changed))).thenReturn(Map.of(0, "Alpha replaced Beta."));

        service.explain(ids);
        evidenceStore.put(ids, List.of(changed));

        assertThat(service.explain(ids).explanations().getFirst().explanation()).isEqualTo("Alpha replaced Beta.");
        verify(gemini).explain("primary", List.of(changed));
    }

    @Test
    void limitsDisplayedEvidenceToOneHundredWords() {
        String firstHundred = "word ".repeat(100).stripTrailing();
        var context = new LinkContext(0, "Alpha", "Beta", firstHundred + " omitted");
        evidenceStore.put(List.of(1L, 2L), List.of(context));
        when(gemini.explain("primary", List.of(context))).thenReturn(Map.of(0, "Alpha used Beta."));

        Edge edge = service.explain(List.of(1L, 2L)).explanations().getFirst();

        assertThat(edge.evidence()).isEqualTo(firstHundred + "…");
        verify(gemini).explain("primary", List.of(context));
    }

    @Test
    void sendsUnexplainedHopsToFallbackAndSkipsDestinationHtml() {
        resolve(1L, 2L, 3L);
        when(wiki.getArticleHtml(1)).thenReturn("<p>Alpha used <a href='/wiki/Beta'>Beta</a> in its original design.</p>");
        when(wiki.getArticleHtml(2)).thenReturn("<p>Beta came from <a href='./Gamma#Origins'>Gamma</a> in an early version.</p>");
        List<LinkContext> contexts = List.of(
                new LinkContext(0, "Alpha", "Beta", "Alpha used Beta in its original design."),
                new LinkContext(1, "Beta", "Gamma", "Beta came from Gamma in an early version."));
        when(gemini.explain("primary", contexts)).thenReturn(Map.of(1, "Beta originated from Gamma."));
        when(gemini.explain("backup", List.of(contexts.getFirst()))).thenReturn(Map.of(0, "Alpha relied on Beta."));

        assertThat(service.explain(List.of(1L, 2L, 3L)).explanations()).containsExactly(
                new Edge(1, 2, "Alpha relied on Beta.", contexts.getFirst().excerpt(), "https://en.wikipedia.org/?curid=1"),
                new Edge(2, 3, "Beta originated from Gamma.", contexts.getLast().excerpt(), "https://en.wikipedia.org/?curid=2"));
        verify(gemini).explain("primary", contexts);
        verify(gemini).explain("backup", List.of(contexts.getFirst()));
        verify(wiki, never()).getArticleHtml(3);
    }

    @Test
    void doesNotInventContextForNavigationOrPlainMentions() {
        resolve(1L, 2L);
        when(wiki.getArticleHtml(1)).thenReturn("""
                <p>Beta is mentioned, without an article link.</p>
                <nav><p>Read <a href='/wiki/Beta'>Beta</a> in this navigation section.</p></nav>
                <p>External <a href='https://example.com/wiki/Beta'>Beta</a> reference only.</p>
                """);

        Edge edge = service.explain(List.of(1L, 2L)).explanations().getFirst();
        assertThat(edge.evidence()).isNull();
        assertThat(edge.explanation()).isEqualTo("No explanatory context was found for this hop.");
        verifyNoInteractions(gemini);
    }

    @Test
    void keepsEvidenceSeparateAfterTwoFailedModelAttempts() {
        resolve(1L, 2L);
        when(wiki.getArticleHtml(1)).thenReturn("<p>Alpha used <a href='/wiki/Beta'>Beta</a> in its original design.</p>");
        when(gemini.explain(any(), any())).thenThrow(
                new GeminiUpstreamException("Unavailable", HttpStatus.SERVICE_UNAVAILABLE));

        Edge edge = service.explain(List.of(1L, 2L)).explanations().getFirst();
        assertThat(edge.explanation()).isNull();
        assertThat(edge.evidence()).contains("original design");
        verify(gemini).explain(eq("backup"), any());
        verify(gemini, never()).explain(eq("third"), any());
    }

    @Test
    void singleArticleHasNoEdgesAndInvalidPathIsRejected() {
        assertThat(service.explain(List.of(1L)).explanations()).isEmpty();
        assertThatThrownBy(() -> service.explain(List.of(1L, -1L))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(wiki, gemini);
    }

    private void resolve(Long... ids) {
        when(wiki.resolvePageIds(eq(List.of(ids)), any(BooleanSupplier.class))).thenReturn(new PageResolutionResult<>(
                Map.of(1L, new CanonicalArticle(1, "Alpha"), 2L, new CanonicalArticle(2, "Beta"),
                        3L, new CanonicalArticle(3, "Gamma")), true));
    }
}
