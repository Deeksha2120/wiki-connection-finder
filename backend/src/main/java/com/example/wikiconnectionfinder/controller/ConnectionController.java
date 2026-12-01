package com.example.wikiconnectionfinder.controller;

import com.example.wikiconnectionfinder.dto.ConnectionRequest;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationRequest;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse;
import com.example.wikiconnectionfinder.service.AiGuidedConnectionService;
import com.example.wikiconnectionfinder.service.ConnectionDetailsService;
import com.example.wikiconnectionfinder.service.ConnectionExplanationService;
import com.example.wikiconnectionfinder.service.ConnectionService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/wiki-con-finder/connections")
public class ConnectionController {
    private final ConnectionService connectionService;
    private final AiGuidedConnectionService aiGuidedConnectionService;
    private final ConnectionDetailsService connectionDetailsService;
    private final ConnectionExplanationService connectionExplanationService;

    public ConnectionController(ConnectionService connectionService,
            AiGuidedConnectionService aiGuidedConnectionService, ConnectionDetailsService connectionDetailsService,
            ConnectionExplanationService connectionExplanationService) {
        this.connectionService = connectionService;
        this.aiGuidedConnectionService = aiGuidedConnectionService;
        this.connectionDetailsService = connectionDetailsService;
        this.connectionExplanationService = connectionExplanationService;
    }

    @PostMapping
    public ConnectionResponse findConnection(@RequestBody ConnectionRequest request) {
        if (request.sourcePageId() == null || request.sourcePageId() < 1) {
            throw new IllegalArgumentException("sourcePageId must be positive");
        }
        if (request.targetPageId() == null || request.targetPageId() < 1) {
            throw new IllegalArgumentException("targetPageId must be positive");
        }
        ConnectionResponse response = Boolean.TRUE.equals(request.aiGuided())
                ? aiGuidedConnectionService.findConnection(request.sourcePageId(), request.targetPageId())
                : connectionService.findConnection(request.sourcePageId(), request.targetPageId());
        return connectionDetailsService.addDescriptions(response);
    }

    @PostMapping("/explain")
    public ConnectionExplanationsResponse explain(@RequestBody ConnectionExplanationRequest request) {
        return connectionExplanationService.explain(request.pageIds());
    }
}
