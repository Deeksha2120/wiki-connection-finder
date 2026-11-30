package com.example.wikiconnectionfinder.service;

import java.util.List;

import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiRankingResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GeminiRankingServiceTest {

    @Test
    void validatesIndicesAndPreservesUniqueRankingOrder() {
        GeminiClient client = mock(GeminiClient.class);
        when(client.rank("Source", "Target", List.of("A", "B", "C"), 20))
                .thenReturn(new GeminiRankingResult(List.of(2, 0, 2, 99, -1, 1), 25));

        var result = new GeminiRankingService(client).rank("Source", "Target", List.of("A", "B", "C"));

        assertThat(result.titles()).containsExactly("C", "A", "B");
        assertThat(result.geminiCallCount()).isEqualTo(1);
        assertThat(result.geminiLatencyMs()).isEqualTo(25);
    }

    @Test
    void emptyCandidatesSkipGemini() {
        GeminiClient client = mock(GeminiClient.class);

        var result = new GeminiRankingService(client).rank("Source", "Target", List.of());

        assertThat(result.titles()).isEmpty();
        assertThat(result.geminiCallCount()).isZero();
        verify(client, never()).rank(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyList(),
                org.mockito.ArgumentMatchers.anyInt());
    }
}
