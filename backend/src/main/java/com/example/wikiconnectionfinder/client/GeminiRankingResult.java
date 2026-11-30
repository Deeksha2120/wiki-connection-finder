package com.example.wikiconnectionfinder.client;

import java.util.List;

public record GeminiRankingResult(List<Integer> candidateIndices, long latencyMs) {
}
