package com.example.wikiconnectionfinder.service;

import java.time.Clock;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import com.example.wikiconnectionfinder.client.GeminiClient;
import com.example.wikiconnectionfinder.client.GeminiRankingResult;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class GeminiRankingService {
    private static final Logger log = LoggerFactory.getLogger(GeminiRankingService.class);
    private static final int MAX_RESULTS = 20;
    private static final long MINUTE_MS = 60_000;
    private static final RankingResult EMPTY_RANKING = new RankingResult(List.of(), 0, 0);

    private final GeminiClient geminiClient;
    private final GeminiRankingCache rankingCache;
    private final List<ModelState> models;
    private final List<ModelState> explanationModels;
    private final int requestsPerMinute;
    private final int explanationRequestsPerMinute;
    private final Clock clock;

    @Autowired
    public GeminiRankingService(GeminiClient geminiClient, @Value("${gemini.models}") String models,
            @Value("${gemini.explanation-models}") String explanationModels,
            @Value("${gemini.requests-per-minute-per-model:15}") int requestsPerMinute,
            @Value("${gemini.explanation-requests-per-minute-per-model:5}") int explanationRequestsPerMinute,
            GeminiRankingCache rankingCache) {
        this(geminiClient, models, explanationModels, requestsPerMinute, explanationRequestsPerMinute, Clock.systemUTC(),
                rankingCache);
    }

    GeminiRankingService(GeminiClient geminiClient, String models, String explanationModels,
            int requestsPerMinute, int explanationRequestsPerMinute, Clock clock, GeminiRankingCache rankingCache) {
        this.geminiClient = geminiClient;
        this.rankingCache = rankingCache;
        Map<String, ModelState> modelStates = new HashMap<>();
        this.models = modelList(models, modelStates);
        this.explanationModels = modelList(explanationModels, modelStates);
        if (this.models.isEmpty() || this.explanationModels.isEmpty()
                || requestsPerMinute < 1 || explanationRequestsPerMinute < 1) {
            throw new IllegalArgumentException("Gemini model list and request limit must be configured");
        }
        this.requestsPerMinute = requestsPerMinute;
        this.explanationRequestsPerMinute = explanationRequestsPerMinute;
        this.clock = clock;
    }

    private static List<ModelState> modelList(String names, Map<String, ModelState> modelStates) {
        return Arrays.stream(names.split(",")).map(String::trim).filter(name -> !name.isEmpty()).distinct()
                .map(name -> modelStates.computeIfAbsent(name, ModelState::new)).toList();
    }

    public RankingResult rank(String currentTitle, String targetTitle, List<String> candidates) {
        return rank(currentTitle, targetTitle, candidates, new Session(2, () -> false));
    }

    RankingResult rank(String currentTitle, String targetTitle, List<String> candidates, Session session) {
        if (candidates.isEmpty() || session.deadlineExceeded.getAsBoolean()) {
            return EMPTY_RANKING;
        }
        var cacheKey = GeminiRankingCache.key(currentTitle, targetTitle, candidates);
        List<String> cached = rankingCache.get(cacheKey);
        if (cached != null) {
            session.cacheHits++;
            return new RankingResult(cached, 0, 0);
        }
        if (!session.canAttempt()) return EMPTY_RANKING;

        int initialAttempts = session.attempts;
        long initialLatency = session.latencyMs;
        GeminiUpstreamException lastFailure = null;
        ModelState previous = null;
        while (session.attempts - initialAttempts < 2 && session.canAttempt()) {
            ModelState model = selectModel(session.preferred, previous);
            if (model == null) {
                break;
            }
            session.attempts++;
            long startedAt = System.nanoTime();
            try {
                log.debug("Gemini ranking request: model={}", model.name);
                GeminiRankingResult result = geminiClient.rank(model.name, currentTitle, targetTitle,
                        candidates, MAX_RESULTS);
                session.preferred = model;
                session.latencyMs += result.latencyMs();
                List<String> titles = validate(result, candidates);
                rankingCache.put(cacheKey, titles);
                return new RankingResult(titles, session.attempts - initialAttempts,
                        session.latencyMs - initialLatency);
            } catch (GeminiUpstreamException failure) {
                session.latencyMs += (System.nanoTime() - startedAt) / 1_000_000;
                if (!applyCooldown(model, failure)) {
                    throw failure;
                }
                lastFailure = failure;
                previous = model;
            }
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
        throw new GeminiUpstreamException("No Gemini ranking model is available", HttpStatus.SERVICE_UNAVAILABLE);
    }

    Map<Integer, String> explain(List<GeminiClient.LinkContext> contexts) {
        Map<Integer, String> explanations = new HashMap<>();
        List<GeminiClient.LinkContext> remaining = contexts;
        int attempts = 0;
        for (ModelState model : explanationModels) {
            if (remaining.isEmpty() || attempts == 2) break;
            int modelLimit = models.contains(model) ? requestsPerMinute : explanationRequestsPerMinute;
            if (!model.tryAcquire(clock.millis(), modelLimit)) {
                log.info("Gemini explanation model skipped: model={}, reason=cooldown or local rate limit", model.name);
                continue;
            }
            attempts++;
            try {
                log.debug("Gemini explanation request: model={}, edges={}", model.name, remaining.size());
                explanations.putAll(geminiClient.explain(model.name, remaining));
                remaining = remaining.stream().filter(context -> !explanations.containsKey(context.edgeIndex())).toList();
            } catch (GeminiUpstreamException failure) {
                applyCooldown(model, failure);
                log.debug("Gemini explanations unavailable: model={}, status={}", model.name, failure.status());
            }
        }
        log.debug("Gemini explanation batch: attempts={}, edges={}, missing={}", attempts, contexts.size(), remaining.size());
        return Map.copyOf(explanations);
    }

    private boolean applyCooldown(ModelState model, GeminiUpstreamException failure) {
        int status = failure.upstreamStatus();
        if (status != 429 && status != 503) return false;
        long now = clock.millis();
        long until = cooldownUntil(failure, now);
        model.coolDown(until);
        log.debug("Gemini model cooling down: model={}, upstreamStatus={}, cooldownMs={}",
                model.name, status, until - now);
        return true;
    }

    private ModelState selectModel(ModelState preferred, ModelState excluded) {
        long now = clock.millis();
        if (preferred != null && preferred != excluded && preferred.tryAcquire(now, requestsPerMinute)) {
            return preferred;
        }
        for (ModelState model : models) {
            if (model != preferred && model != excluded && model.tryAcquire(now, requestsPerMinute)) {
                return model;
            }
        }
        return null;
    }

    private long cooldownUntil(GeminiUpstreamException failure, long now) {
        long fallback = now + (failure.upstreamStatus() == 429 ? MINUTE_MS : 30_000);
        String retryAfter = failure.retryAfter();
        if (retryAfter == null) {
            return fallback;
        }
        try {
            return Math.max(fallback, Math.addExact(now, Math.multiplyExact(Long.parseLong(retryAfter), 1_000)));
        } catch (NumberFormatException | ArithmeticException ignored) {
            try {
                return Math.max(fallback, ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME)
                        .toInstant().toEpochMilli());
            } catch (DateTimeParseException | ArithmeticException invalidHeader) {
                return fallback;
            }
        }
    }

    private List<String> validate(GeminiRankingResult geminiResult, List<String> candidates) {
        List<String> rankedTitles = new ArrayList<>();
        Set<Integer> seenIndices = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();
        for (Integer index : geminiResult.candidateIndices()) {
            if (index == null || index < 0 || index >= candidates.size() || !seenIndices.add(index)) {
                continue;
            }
            String title = candidates.get(index);
            if (seenTitles.add(title)) {
                rankedTitles.add(title);
            }
            if (rankedTitles.size() == MAX_RESULTS) {
                break;
            }
        }
        return List.copyOf(rankedTitles);
    }

    static final class Session {
        private final int maxAttempts;
        private final BooleanSupplier deadlineExceeded;
        private ModelState preferred;
        private int attempts;
        private int cacheHits;
        private long latencyMs;

        Session(int maxAttempts, BooleanSupplier deadlineExceeded) {
            this.maxAttempts = maxAttempts;
            this.deadlineExceeded = deadlineExceeded;
        }

        private boolean canAttempt() {
            return attempts < maxAttempts && !deadlineExceeded.getAsBoolean();
        }

        int attempts() {
            return attempts;
        }

        int cacheHits() {
            return cacheHits;
        }

        long latencyMs() {
            return latencyMs;
        }
    }

    private static final class ModelState {
        private final String name;
        private final ArrayDeque<Long> requests = new ArrayDeque<>();
        private long cooldownUntil = Long.MIN_VALUE;

        ModelState(String name) {
            this.name = name;
        }

        synchronized boolean tryAcquire(long now, int limit) {
            while (!requests.isEmpty() && requests.getFirst() <= now - MINUTE_MS) {
                requests.removeFirst();
            }
            if (now < cooldownUntil || requests.size() >= limit) {
                return false;
            }
            requests.addLast(now);
            return true;
        }

        synchronized void coolDown(long until) {
            cooldownUntil = Math.max(cooldownUntil, until);
        }
    }

    public record RankingResult(List<String> titles, int geminiCallCount, long geminiLatencyMs) {
    }
}
