package com.example.wikiconnectionfinder.controller;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.example.wikiconnectionfinder.dto.ArticleExplored;
import com.example.wikiconnectionfinder.dto.ConnectionRequest;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationRequest;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse;
import com.example.wikiconnectionfinder.exception.ApiExceptionHandler;
import com.example.wikiconnectionfinder.exception.InvalidRequestException;
import com.example.wikiconnectionfinder.service.AiGuidedConnectionService;
import com.example.wikiconnectionfinder.service.ConnectionDetailsService;
import com.example.wikiconnectionfinder.service.ConnectionExplanationService;
import com.example.wikiconnectionfinder.service.ConnectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/wiki-con-finder/connections")
public class ConnectionController {
    private static final Logger log = LoggerFactory.getLogger(ConnectionController.class);

    private final ConnectionService connectionService;
    private final AiGuidedConnectionService aiGuidedConnectionService;
    private final ConnectionDetailsService connectionDetailsService;
    private final ConnectionExplanationService connectionExplanationService;
    private final TaskExecutor searchExecutor;

    public ConnectionController(ConnectionService connectionService,
            AiGuidedConnectionService aiGuidedConnectionService, ConnectionDetailsService connectionDetailsService,
            ConnectionExplanationService connectionExplanationService,
            @Qualifier("applicationTaskExecutor") TaskExecutor searchExecutor) {
        this.connectionService = connectionService;
        this.aiGuidedConnectionService = aiGuidedConnectionService;
        this.connectionDetailsService = connectionDetailsService;
        this.connectionExplanationService = connectionExplanationService;
        this.searchExecutor = searchExecutor;
    }

    @PostMapping
    public ConnectionResponse findConnection(@RequestBody ConnectionRequest request) {
        validate(request);
        ConnectionResponse response = Boolean.TRUE.equals(request.aiGuided())
                ? aiGuidedConnectionService.findConnection(request.sourcePageId(), request.targetPageId())
                : connectionService.findConnection(request.sourcePageId(), request.targetPageId());
        return connectionDetailsService.addDescriptions(response);
    }

    @PostMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> streamConnection(@RequestBody ConnectionRequest request) {
        validate(request);
        // The search services enforce their own deadlines.
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean disconnected = new AtomicBoolean();
        emitter.onCompletion(() -> disconnected.set(true));
        emitter.onError(error -> disconnected.set(true));
        searchExecutor.execute(() -> streamSearch(request, emitter, disconnected));
        return ResponseEntity.ok()
                .header("Cache-Control", "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    private void streamSearch(ConnectionRequest request, SseEmitter emitter, AtomicBoolean disconnected) {
        Consumer<ArticleExplored> onExplored = article -> send(emitter, disconnected, "ARTICLE_EXPLORED", article);
        try {
            ConnectionResponse result = Boolean.TRUE.equals(request.aiGuided())
                    ? aiGuidedConnectionService.findConnection(request.sourcePageId(), request.targetPageId(), onExplored)
                    : connectionService.findConnection(request.sourcePageId(), request.targetPageId(), onExplored);
            send(emitter, disconnected, "SEARCH_COMPLETED", connectionDetailsService.addDescriptions(result));
        } catch (CancellationException exception) {
            return;
        } catch (RuntimeException exception) {
            String detail = ApiExceptionHandler.safeProblem(exception).getDetail();
            try {
                send(emitter, disconnected, "SEARCH_ERROR", Map.of("detail", detail));
            } catch (CancellationException cancelled) {
                return;
            } catch (RuntimeException sendFailure) {
                log.error("Could not send search error event: type={}", sendFailure.getClass().getSimpleName());
                emitter.completeWithError(new IllegalStateException("Could not send search error event"));
                return;
            }
        }
        emitter.complete();
    }

    private void send(SseEmitter emitter, AtomicBoolean disconnected, String event, Object data) {
        if (disconnected.get()) {
            throw new CancellationException();
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException exception) {
            throw new CancellationException("Search stream disconnected");
        }
    }

    private void validate(ConnectionRequest request) {
        if (request.sourcePageId() == null || request.sourcePageId() < 1) {
            throw new InvalidRequestException("sourcePageId must be positive");
        }
        if (request.targetPageId() == null || request.targetPageId() < 1) {
            throw new InvalidRequestException("targetPageId must be positive");
        }
    }

    @PostMapping("/explain")
    public ConnectionExplanationsResponse explain(@RequestBody ConnectionExplanationRequest request) {
        return connectionExplanationService.explain(request.pageIds());
    }
}
