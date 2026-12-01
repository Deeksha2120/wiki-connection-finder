package com.example.wikiconnectionfinder.dto;

public record ConnectionPathArticle(long pageId, String title, String description) {
    public ConnectionPathArticle(long pageId, String title) {
        this(pageId, title, null);
    }
}
