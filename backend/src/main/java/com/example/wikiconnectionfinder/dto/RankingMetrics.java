package com.example.wikiconnectionfinder.dto;

public record RankingMetrics(
        int totalCandidates,
        int geminiCallCount,
        long geminiLatencyMs,
        long totalLatencyMs) {
}
