package com.example.wikiconnectionfinder.controller;

import com.example.wikiconnectionfinder.exception.InvalidRequestException;

import com.example.wikiconnectionfinder.dto.RankingRequest;
import com.example.wikiconnectionfinder.dto.RankingResponse;
import com.example.wikiconnectionfinder.service.RankingService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/wiki-con-finder/rank")
public class RankingController {
    private final RankingService rankingService;

    public RankingController(RankingService rankingService) {
        this.rankingService = rankingService;
    }

    @PostMapping
    public RankingResponse rank(@RequestBody RankingRequest request) {
        if (request.sourcePageId() == null || request.sourcePageId() < 1) {
            throw new InvalidRequestException("sourcePageId must be positive");
        }
        if (request.targetPageId() == null || request.targetPageId() < 1) {
            throw new InvalidRequestException("targetPageId must be positive");
        }
        return rankingService.rank(request.sourcePageId(), request.targetPageId());
    }
}
