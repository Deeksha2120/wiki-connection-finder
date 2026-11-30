package com.example.wikiconnectionfinder.dto;

public record ConnectionRequest(Long sourcePageId, Long targetPageId, Boolean aiGuided) {
}
