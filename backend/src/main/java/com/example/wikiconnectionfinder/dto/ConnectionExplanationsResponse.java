package com.example.wikiconnectionfinder.dto;

import java.util.List;

public record ConnectionExplanationsResponse(List<Edge> explanations) {
    public record Edge(long fromPageId, long toPageId, String explanation, String evidence, String sourceUrl) {
    }
}
