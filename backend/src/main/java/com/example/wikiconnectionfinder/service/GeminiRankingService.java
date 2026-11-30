package com.example.wikiconnectionfinder.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiRankingResult;
import org.springframework.stereotype.Service;

@Service
public class GeminiRankingService {
    private static final int MAX_RESULTS = 20;

    private final GeminiClient geminiClient;

    public GeminiRankingService(GeminiClient geminiClient) {
        this.geminiClient = geminiClient;
    }

    public RankingResult rank(String currentTitle, String targetTitle, List<String> candidates) {
        if (candidates.isEmpty()) {
            return new RankingResult(List.of(), 0, 0);
        }
        GeminiRankingResult geminiResult = geminiClient.rank(
                currentTitle, targetTitle, candidates, MAX_RESULTS);
        List<String> rankedTitles = new ArrayList<>();
        Set<Integer> seenIndices = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();
        for (Integer index : geminiResult.candidateIndices()) {
            if (index == null || index < 0 || index >= candidates.size() || !seenIndices.add(index)) {
                continue;
            }
            String title = candidates.get(index);
            if (seenTitles.add(title)) {
                rankedTitles.add(title);
            }
            if (rankedTitles.size() == MAX_RESULTS) {
                break;
            }
        }
        return new RankingResult(List.copyOf(rankedTitles), 1, geminiResult.latencyMs());
    }

    public record RankingResult(List<String> titles, int geminiCallCount, long geminiLatencyMs) {
    }
}
