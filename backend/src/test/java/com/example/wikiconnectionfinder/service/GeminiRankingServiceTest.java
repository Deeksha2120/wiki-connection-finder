package com.example.wikiconnectionfinder.service;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiRankingResult;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientResponseException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeminiRankingServiceTest {

    @Test
    void validatesIndicesAndPreservesUniqueRankingOrder() {
        GeminiClient client = mock(GeminiClient.class);
        when(client.rank("primary", "Source", "Target", List.of("A", "B", "C"), 20))
                .thenReturn(new GeminiRankingResult(List.of(2, 0, 2, 99, -1, 1), 25));

        var result = service(client, 15)
                .rank("Source", "Target", List.of("A", "B", "C"));

        assertThat(result.titles()).containsExactly("C", "A", "B");
        assertThat(result.geminiCallCount()).isEqualTo(1);
        assertThat(result.geminiLatencyMs()).isEqualTo(25);
    }

    @Test
    void emptyCandidatesSkipGemini() {
        GeminiClient client = mock(GeminiClient.class);

        var result = service(client, 15).rank("Source", "Target", List.of());

        assertThat(result.titles()).isEmpty();
        assertThat(result.geminiCallCount()).isZero();
        verify(client, never()).rank(anyString(), anyString(), anyString(), anyList(), anyInt());
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {"TOO_MANY_REQUESTS", "SERVICE_UNAVAILABLE"})
    void switchesAndSticksToBackupWhilePrimaryRecovers(HttpStatus status) {
        GeminiClient client = mock(GeminiClient.class);
        Clock clock = mock(Clock.class);
        when(clock.millis()).thenReturn(0L);
        when(client.rank("primary", "Source", "Target", List.of("A"), 20))
                .thenThrow(upstream(status)).thenReturn(new GeminiRankingResult(List.of(0), 20));
        when(client.rank("backup", "Source", "Target", List.of("A"), 20))
                .thenReturn(new GeminiRankingResult(List.of(0), 30));
        var service = new GeminiRankingService(client, "primary,backup", "hydrogen,flash", 15, 5, clock);
        var session = new GeminiRankingService.Session(4, () -> false);

        assertThat(service.rank("Source", "Target", List.of("A"), session).geminiCallCount()).isEqualTo(2);
        when(clock.millis()).thenReturn(90_000L);
        assertThat(service.rank("Source", "Target", List.of("A")).geminiLatencyMs()).isEqualTo(30);
        when(clock.millis()).thenReturn(120_000L);
        assertThat(service.rank("Source", "Target", List.of("A"), session).geminiLatencyMs()).isEqualTo(30);
        assertThat(service.rank("Source", "Target", List.of("A")).geminiLatencyMs()).isEqualTo(20);
    }

    @Test
    void doesNotStartBackupWhenAttemptBudgetIsSpent() {
        assertBackupSkipped(new AtomicBoolean(), 1);
    }

    @Test
    void doesNotStartBackupAfterDeadline() {
        assertBackupSkipped(new AtomicBoolean(), 2);
    }

    @Test
    void reservesRequestsAcrossSearchesBeforeSendingThem() {
        GeminiClient client = mock(GeminiClient.class);
        var service = service(client, 1);
        when(client.rank(anyString(), eq("Source"), eq("Target"), eq(List.of("A")), eq(20)))
                .thenReturn(new GeminiRankingResult(List.of(0), 10));

        service.rank("Source", "Target", List.of("A"));
        service.rank("Source", "Target", List.of("A"));
        assertThatThrownBy(() -> service.rank("Source", "Target", List.of("A")))
                .hasMessage("No Gemini ranking model is available");
        verify(client).rank("primary", "Source", "Target", List.of("A"), 20);
        verify(client).rank("backup", "Source", "Target", List.of("A"), 20);
    }

    private void assertBackupSkipped(AtomicBoolean expired, int budget) {
        GeminiClient client = mock(GeminiClient.class);
        var service = service(client, 15);
        when(client.rank("primary", "Source", "Target", List.of("A"), 20)).thenAnswer(invocation -> {
            expired.set(true);
            throw upstream(HttpStatus.SERVICE_UNAVAILABLE);
        });
        var session = new GeminiRankingService.Session(budget, () -> budget > 1 && expired.get());

        assertThatThrownBy(() -> service.rank("Source", "Target", List.of("A"), session))
                .isInstanceOf(GeminiUpstreamException.class);
        assertThat(session.attempts()).isEqualTo(1);
        verify(client, never()).rank(eq("backup"), anyString(), anyString(), anyList(), anyInt());
    }

    @Test
    void usesExplanationModelsWhenRankingIsAtItsLimitAndSkipsModelInCooldown() {
        GeminiClient client = mock(GeminiClient.class);
        var service = service(client, 1);
        when(client.rank(anyString(), eq("Source"), eq("Target"), eq(List.of("A")), eq(20)))
                .thenReturn(new GeminiRankingResult(List.of(0), 10));
        var contexts = List.of(new GeminiClient.LinkContext(0, "Source", "Target", "Evidence"));
        when(client.explain("hydrogen", contexts)).thenThrow(upstream(HttpStatus.TOO_MANY_REQUESTS));
        when(client.explain("flash", contexts)).thenReturn(Map.of(0, "A concise explanation."));

        service.rank("Source", "Target", List.of("A"));
        service.rank("Source", "Target", List.of("A"));
        assertThat(service.explain(contexts)).containsEntry(0, "A concise explanation.");
        assertThat(service.explain(contexts)).containsEntry(0, "A concise explanation.");
        verify(client).explain("hydrogen", contexts);
        verify(client, org.mockito.Mockito.times(2)).explain("flash", contexts);
    }

    private GeminiRankingService service(GeminiClient client, int rankingLimit) {
        return new GeminiRankingService(client, "primary,backup", "hydrogen,flash", rankingLimit, 5);
    }

    @Test
    void usesSharedFallbackAfterPrimaryTimeoutWhenRankingModelStillHasQuota() {
        GeminiClient client = mock(GeminiClient.class);
        var service = new GeminiRankingService(client, "lite", "flash,lite", 15, 5);
        var candidates = List.of("A");
        when(client.rank("lite", "Source", "Target", candidates, 20))
                .thenReturn(new GeminiRankingResult(List.of(0), 10));
        for (int i = 0; i < 5; i++) {
            service.rank("Source", "Target", candidates);
        }
        var contexts = List.of(new GeminiClient.LinkContext(0, "Source", "Target", "Evidence"));
        when(client.explain("flash", contexts))
                .thenThrow(new GeminiUpstreamException("Gemini request timed out", HttpStatus.GATEWAY_TIMEOUT));
        when(client.explain("lite", contexts)).thenReturn(Map.of(0, "A concise explanation."));

        assertThat(service.explain(contexts)).containsEntry(0, "A concise explanation.");
        verify(client).explain("lite", contexts);
    }

    private GeminiUpstreamException upstream(HttpStatus status) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "120");
        return new GeminiUpstreamException("Gemini request failed", HttpStatus.SERVICE_UNAVAILABLE,
                new RestClientResponseException("Upstream failure", status.value(), status.getReasonPhrase(),
                        headers, null, null));
    }
}
