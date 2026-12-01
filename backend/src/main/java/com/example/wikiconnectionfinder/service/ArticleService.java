package com.example.wikiconnectionfinder.service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ArticleLinksResponse;
import com.example.wikiconnectionfinder.dto.ArticleSearchResponse;
import com.example.wikiconnectionfinder.dto.ArticleSummary;
import com.example.wikiconnectionfinder.exception.WikipediaUpstreamException;
import org.springframework.stereotype.Service;

@Service
public class ArticleService {
    private final WikipediaClient wikipediaClient;

    public ArticleService(WikipediaClient wikipediaClient) {
        this.wikipediaClient = wikipediaClient;
    }

    public ArticleSearchResponse search(String query, int limit) {
        return new ArticleSearchResponse(wikipediaClient.search(query, limit));
    }

    public Map<String, ArticleSummary> resolveTitles(List<String> titles) {
        var resolved = wikipediaClient.resolveTitles(titles, () -> false);
        if (!resolved.complete()) {
            throw new WikipediaUpstreamException("Wikipedia returned incomplete article information");
        }
        Map<String, ArticleSummary> articles = new LinkedHashMap<>();
        resolved.articles().forEach((requested, article) -> articles.put(requested,
                new ArticleSummary(article.pageId(), article.title(), null,
                        "https://en.wikipedia.org/?curid=" + article.pageId())));
        return articles;
    }

    public ArticleLinksResponse getOutgoingLinks(long pageId) {
        return wikipediaClient.getOutgoingLinks(pageId);
    }
}
