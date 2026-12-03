package com.example.wikiconnectionfinder.service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiRankingResult;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
        var service = new GeminiRankingService(client, "primary,backup", "hydrogen,flash", 15, 5, clock,
                disabledCache());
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

    @Test
    void reusesValidatedRankingWithoutSpendingAnotherCall() {
        GeminiClient client = mock(GeminiClient.class);
        List<String> candidates = List.of("A", "B");
        when(client.rank("primary", "Source", "Target", candidates, 20))
                .thenReturn(new GeminiRankingResult(List.of(1, 5, 0), 15));
        var service = service(client, 1, new GeminiRankingCache(2, Duration.ofHours(24), System::nanoTime));

        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isEqualTo(1);
        var freshSession = new GeminiRankingService.Session(0, () -> false);
        var cached = service.rank("Source", "Target", candidates, freshSession);

        assertThat(cached.titles()).containsExactly("B", "A");
        assertThat(cached.geminiCallCount()).isZero();
        assertThat(cached.geminiLatencyMs()).isZero();
        assertThat(freshSession.cacheHits()).isEqualTo(1);
        verify(client).rank(anyString(), anyString(), anyString(), anyList(), anyInt());
    }

    @Test
    void cacheMissesForDifferentTitlesOrCandidateOrderAndExpiresAfterTtl() {
        GeminiClient client = mock(GeminiClient.class);
        when(client.rank(anyString(), anyString(), anyString(), anyList(), anyInt()))
                .thenReturn(new GeminiRankingResult(List.of(0), 10));
        AtomicLong now = new AtomicLong();
        Duration ttl = Duration.ofHours(24);
        var service = service(client, 15, new GeminiRankingCache(5, ttl, now::get));
        List<String> candidates = List.of("A", "B");

        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isEqualTo(1);
        assertThat(service.rank("Other source", "Target", candidates).geminiCallCount()).isEqualTo(1);
        assertThat(service.rank("Source", "Other target", candidates).geminiCallCount()).isEqualTo(1);
        assertThat(service.rank("Source", "Target", List.of("B", "A")).titles()).containsExactly("B");
        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isZero();

        now.set(ttl.toNanos());
        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isEqualTo(1);
    }

    @Test
    void skipsCachingInvalidRankingsAndEvictsLeastRecentlyUsedEntry() {
        GeminiClient client = mock(GeminiClient.class);
        List<String> candidates = List.of("A");
        when(client.rank("primary", "Source", "Target", candidates, 20))
                .thenReturn(new GeminiRankingResult(List.of(99), 10), new GeminiRankingResult(List.of(0), 10));
        when(client.rank("primary", "Other source", "Target", candidates, 20))
                .thenReturn(new GeminiRankingResult(List.of(0), 10));
        var service = service(client, 15, new GeminiRankingCache(1, Duration.ofHours(24), System::nanoTime));

        assertThat(service.rank("Source", "Target", candidates).titles()).isEmpty();
        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isEqualTo(1);
        service.rank("Other source", "Target", candidates);
        assertThat(service.rank("Source", "Target", candidates).geminiCallCount()).isEqualTo(1);
        verify(client, times(3)).rank("primary", "Source", "Target", candidates, 20);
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
        return service(client, rankingLimit, disabledCache());
    }

    private GeminiRankingService service(GeminiClient client, int rankingLimit, GeminiRankingCache cache) {
        return new GeminiRankingService(client, "primary,backup", "hydrogen,flash", rankingLimit, 5, cache);
    }

    private GeminiRankingCache disabledCache() {
        return new GeminiRankingCache(0, Duration.ofHours(24), System::nanoTime);
    }

    @Test
    void usesSharedFallbackAfterPrimaryTimeoutWhenRankingModelStillHasQuota() {
        GeminiClient client = mock(GeminiClient.class);
        var service = new GeminiRankingService(client, "lite", "flash,lite", 15, 5, disabledCache());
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
        return new GeminiUpstreamException("Gemini request failed", HttpStatus.SERVICE_UNAVAILABLE,
                status.value(), "120");
    }
}
