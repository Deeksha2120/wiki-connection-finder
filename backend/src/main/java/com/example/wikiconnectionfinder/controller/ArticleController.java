package com.example.wikiconnectionfinder.controller;

import com.example.wikiconnectionfinder.exception.InvalidRequestException;

import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.dto.ArticleLinksResponse;
import com.example.wikiconnectionfinder.dto.ArticleResolutionRequest;
import com.example.wikiconnectionfinder.dto.ArticleSearchResponse;
import com.example.wikiconnectionfinder.dto.ArticleSummary;
import com.example.wikiconnectionfinder.service.ArticleService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/wiki-con-finder/articles")
public class ArticleController {
    private final ArticleService articleService;

    public ArticleController(ArticleService articleService) {
        this.articleService = articleService;
    }

    @GetMapping("/search")
    public ArticleSearchResponse search(@RequestParam String q,
            @RequestParam(defaultValue = "5") int limit) {
        if (q == null || q.isBlank()) {
            throw new InvalidRequestException("q must not be blank");
        }
        if (limit < 1 || limit > 20) {
            throw new InvalidRequestException("limit must be between 1 and 20");
        }
        return articleService.search(q.trim(), limit);
    }

    @PostMapping("/resolve")
    public Map<String, ArticleSummary> resolve(@RequestBody ArticleResolutionRequest request) {
        List<String> titles = request.titles();
        if (titles == null || titles.isEmpty() || titles.size() > 20
                || titles.stream().anyMatch(title -> title == null || title.isBlank() || title.length() > 255
                        || title.indexOf('|') >= 0 || title.indexOf('\u001f') >= 0)) {
            throw new InvalidRequestException("titles must contain 1 to 20 valid Wikipedia article titles");
        }
        return articleService.resolveTitles(titles.stream().map(String::strip).distinct().toList());
    }

    @GetMapping("/{pageId}/links")
    public ArticleLinksResponse links(@PathVariable long pageId) {
        if (pageId < 1) {
            throw new InvalidRequestException("pageId must be positive");
        }
        return articleService.getOutgoingLinks(pageId);
    }
}
