package com.example.wikiconnectionfinder.dto;

import java.util.List;

public record RankingResponse(
        long sourcePageId,
        String sourceTitle,
        long targetPageId,
        String targetTitle,
        boolean directLink,
        List<RankedCandidate> rankedCandidates,
        boolean outgoingLinksTruncated,
        RankingMetrics metrics) {
}
