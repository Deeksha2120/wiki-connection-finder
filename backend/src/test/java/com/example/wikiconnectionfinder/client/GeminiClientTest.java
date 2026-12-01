package com.example.wikiconnectionfinder.client;

import java.util.List;

import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadGateway;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiClientTest {
    private MockRestServiceServer server;
    private RestClient restClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta");
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
    }

    @Test
    void parsesStructuredCandidateIndices() {
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[
                          {"text":"{\\"candidateIndices\\":[2,0,2]}"}
                        ]}}]}
                        """, MediaType.APPLICATION_JSON));

        GeminiRankingResult result = new GeminiClient(restClient, new ObjectMapper(),
                "test-key").rank("gemini-test", "Source", "Target",
                        java.util.List.of("A", "B", "C"), 20);

        assertThat(result.candidateIndices()).containsExactly(2, 0, 2);
        assertThat(result.latencyMs()).isNotNegative();
        server.verify();
    }

    @Test
    void rejectsMalformedStructuredResponse() {
        server.expect(method(HttpMethod.POST)).andRespond(withSuccess("""
                {"candidates":[{"content":{"parts":[{"text":"not-json"}]}}]}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new GeminiClient(restClient, new ObjectMapper(),
                "test-key").rank("gemini-test", "Source", "Target", java.util.List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini returned malformed JSON");
    }

    @Test
    void requestsOneStructuredExplanationBatch() {
        server.expect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.generationConfig.responseJsonSchema.properties.explanations.maxItems").value(2))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"{\\"explanations\\":[
                          {\\"edgeIndex\\":2,\\"explanation\\":\\"Beta links to Gamma.\\"},
                          {\\"edgeIndex\\":0,\\"explanation\\":\\"Alpha links to Beta.\\"}]}"}]}}]}
                        """.replace("\n", ""), MediaType.APPLICATION_JSON));

        assertThat(new GeminiClient(restClient, new ObjectMapper(), "test-key").explain("gemini-test", List.of(
                new GeminiClient.LinkContext(0, "Alpha", "Beta", "Alpha used Beta."),
                new GeminiClient.LinkContext(2, "Beta", "Gamma", "Beta came from Gamma."))))
                .containsEntry(0, "Alpha links to Beta.").containsEntry(2, "Beta links to Gamma.");
        server.verify();
    }

    @Test
    void handlesUpstreamErrorWithoutExposingKey() {
        server.expect(method(HttpMethod.POST)).andRespond(withBadGateway());

        assertThatThrownBy(() -> new GeminiClient(restClient, new ObjectMapper(),
                "secret-key").rank("gemini-test", "Source", "Target", java.util.List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini request failed")
                .hasMessageNotContaining("secret-key");
    }
}
