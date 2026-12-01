package com.example.wikiconnectionfinder.service;

import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ConnectionPathArticle;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.exception.WikipediaUpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ConnectionDetailsService {
    private static final Logger log = LoggerFactory.getLogger(ConnectionDetailsService.class);
    private final WikipediaClient wikipediaClient;

    public ConnectionDetailsService(WikipediaClient wikipediaClient) {
        this.wikipediaClient = wikipediaClient;
    }

    public ConnectionResponse addDescriptions(ConnectionResponse response) {
        if (response.path().isEmpty()) return response;

        List<Long> ids = response.path().stream().map(ConnectionPathArticle::pageId).distinct().toList();
        Map<Long, String> descriptions;
        try {
            descriptions = wikipediaClient.getArticleDescriptions(ids);
        } catch (WikipediaUpstreamException exception) {
            log.warn("Wikipedia path descriptions unavailable: {}", exception.getMessage());
            return response;
        }
        List<ConnectionPathArticle> path = response.path().stream()
                .map(article -> new ConnectionPathArticle(article.pageId(), article.title(),
                        descriptions.get(article.pageId())))
                .toList();
        return new ConnectionResponse(response.status(), response.limitReason(), path, response.degrees(),
                response.expandedArticles(), response.shortestPathGuaranteed());
    }
}
