package com.example.wikiconnectionfinder.client;

import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class GeminiClient {
    private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;

    public GeminiClient(@Qualifier("geminiRestClient") RestClient restClient,
            ObjectMapper objectMapper,
            @Value("${GEMINI_API_KEY:}") String apiKey,
            @Value("${gemini.model:gemini-3.5-flash-lite}") String model) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
    }

    public GeminiRankingResult rank(String currentTitle, String targetTitle,
            List<String> candidates, int limit) {
        if (apiKey.isBlank()) {
            throw new GeminiUpstreamException("Gemini API is not configured", HttpStatus.SERVICE_UNAVAILABLE);
        }
        String prompt = prompt(currentTitle, targetTitle, candidates, limit);
        log.trace("Gemini ranking prompt:\n{}", prompt);
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of("candidateIndices", Map.of(
                        "type", "array",
                        "items", Map.of("type", "integer"),
                        "maxItems", limit)),
                "required", List.of("candidateIndices"),
                "additionalProperties", false);
        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of(
                        "temperature", 0,
                        "responseMimeType", "application/json",
                        "responseJsonSchema", schema));

        long startedAt = System.nanoTime();
        try {
            JsonNode response = restClient.post()
                    .uri("/models/{model}:generateContent", model)
                    .header("x-goog-api-key", apiKey)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            long latencyMs = (System.nanoTime() - startedAt) / 1_000_000;
            return new GeminiRankingResult(parseIndices(response), latencyMs);
        } catch (GeminiUpstreamException exception) {
            throw exception;
        } catch (RestClientResponseException exception) {
            log.error("Gemini HTTP request failed with status {}", exception.getStatusCode(), exception);
            HttpStatus status = exception.getStatusCode().value() == 429
                    || exception.getStatusCode().is5xxServerError()
                    ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY;
            throw new GeminiUpstreamException("Gemini request failed", status, exception);
        } catch (RestClientException exception) {
            boolean timeout = hasCause(exception, HttpTimeoutException.class);
            log.error("Gemini request failed without an HTTP response (timeout={})", timeout, exception);
            throw new GeminiUpstreamException(
                    timeout ? "Gemini request timed out" : "Gemini request failed",
                    timeout ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY, exception);
        }
    }

    private List<Integer> parseIndices(JsonNode response) {
        if (response == null || response.isNull()) {
            throw new GeminiUpstreamException("Gemini returned an empty response", HttpStatus.BAD_GATEWAY);
        }
        String text = response.path("candidates").path(0).path("content").path("parts").path(0)
                .path("text").asText(null);
        if (text == null) {
            throw new GeminiUpstreamException("Gemini returned an invalid response", HttpStatus.BAD_GATEWAY);
        }
        try {
            JsonNode indices = objectMapper.readTree(text).path("candidateIndices");
            if (!indices.isArray()) {
                throw new GeminiUpstreamException("Gemini returned an invalid response", HttpStatus.BAD_GATEWAY);
            }
            List<Integer> result = new ArrayList<>();
            for (JsonNode index : indices) {
                if (!index.isIntegralNumber()) {
                    throw new GeminiUpstreamException("Gemini returned an invalid response", HttpStatus.BAD_GATEWAY);
                }
                result.add(index.intValue());
            }
            return List.copyOf(result);
        } catch (JsonProcessingException exception) {
            throw new GeminiUpstreamException("Gemini returned malformed JSON", HttpStatus.BAD_GATEWAY, exception);
        }
    }

    private String prompt(String currentTitle, String targetTitle, List<String> candidates, int limit) {
        StringBuilder prompt = new StringBuilder()
                .append("You are selecting the next Wikipedia articles to explore in a hyperlink search.\n\n")
                .append("Current article: ").append(currentTitle).append('\n')
                .append("Target article: ").append(targetTitle).append("\n\n")
                .append("Your task is to select up to ").append(limit)
                .append(" outgoing links that are most promising for reaching the target through further Wikipedia links.\n\n")
                .append("Prioritize:\n")
                .append("1. Articles directly related to the target.\n")
                .append("2. Articles connecting the current topic to the target's field, people, institutions, or history.\n")
                .append("3. Broad articles that could lead into the target's field.\n\n")
                .append("Avoid:\n")
                .append("- Articles that are only related to the current article.\n")
                .append("- Narrow technical articles unlikely to connect to the target.\n\n")
                .append("When selecting candidates, favor different plausible routes toward the target rather than ")
                .append("multiple articles from the same topic cluster. For example, consider bridges through people, ")
                .append("scientific fields, institutions, historical events, or broad concepts. Prioritize relevance ")
                .append("to the target over similarity to the current article.\n\n")
                .append("Important:\n")
                .append("- Every candidate is a real outgoing link from the current article.\n")
                .append("- You do not know the candidates' actual outgoing links.\n")
                .append("- Do not assume a specific hyperlink exists.\n")
                .append("- Treat candidate order as arbitrary. Do not use list position as a ranking signal.\n")
                .append("- Select only candidate indices from the list.\n")
                .append("- Return up to ").append(limit)
                .append(" unique zero-based indices, ordered from most to least promising.\n\n")
                .append("Candidates:\n");
        for (int index = 0; index < candidates.size(); index++) {
            prompt.append(index).append(": ").append(candidates.get(index)).append('\n');
        }
        return prompt.toString();
    }

    private boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
