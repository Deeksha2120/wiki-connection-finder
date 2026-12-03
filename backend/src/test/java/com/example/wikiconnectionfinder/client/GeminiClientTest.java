package com.example.wikiconnectionfinder.client;

import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadGateway;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(OutputCaptureExtension.class)
class GeminiClientTest {
    private MockRestServiceServer server;
    private RestClient restClient;
    private MockRestServiceServer explanationServer;
    private RestClient explanationRestClient;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta");
        server = MockRestServiceServer.bindTo(builder).build();
        restClient = builder.build();
        RestClient.Builder explanationBuilder = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta");
        explanationServer = MockRestServiceServer.bindTo(explanationBuilder).build();
        explanationRestClient = explanationBuilder.build();
    }

    @Test
    void parsesStructuredCandidateIndices() {
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-test:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "test-key"))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig").doesNotExist())
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[
                          {"text":"{\\"candidateIndices\\":[2,0,2]}"}
                        ]}}]}
                        """, MediaType.APPLICATION_JSON));

        GeminiRankingResult result = new GeminiClient(restClient, explanationRestClient, new ObjectMapper(),
                " test-key \n").rank("gemini-test", "Source", "Target",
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

        assertThatThrownBy(() -> new GeminiClient(restClient, explanationRestClient, new ObjectMapper(),
                "test-key").rank("gemini-test", "Source", "Target", java.util.List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini returned malformed JSON");
    }

    @Test
    void requestsOneStructuredExplanationBatch() {
        explanationServer.expect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig.thinkingLevel").value("LOW"))
                .andExpect(jsonPath("$.generationConfig.responseJsonSchema.properties.explanations.maxItems").value(2))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value(containsString("one or two short sentences totaling 40 to 240 characters")))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value(containsString("Keep the direction and scope precise")))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value(containsString("who did what")))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"{\\"explanations\\":[
                          {\\"edgeIndex\\":2,\\"explanation\\":\\"Beta originated from an early version of Gamma.\\"},
                          {\\"edgeIndex\\":0,\\"explanation\\":\\"Alpha relied on Beta in its original design.\\"}]}"}]}}]}
                        """.replace("\n", ""), MediaType.APPLICATION_JSON));

        assertThat(new GeminiClient(restClient, explanationRestClient, new ObjectMapper(), "test-key")
                .explain("gemini-3.6-flash", List.of(
                new GeminiClient.LinkContext(0, "Alpha", "Beta", "Alpha used Beta in its original design."),
                new GeminiClient.LinkContext(2, "Beta", "Gamma", "Beta came from an early version of Gamma."))))
                .containsEntry(0, "Alpha relied on Beta in its original design.")
                .containsEntry(2, "Beta originated from an early version of Gamma.");
        explanationServer.verify();
    }

    @Test
    void enforcesExplanationLengthsAfterNormalizingWhitespaceAndChecksEdgeIndices() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String minimum = "x".repeat(40);
        String maximum = "x".repeat(240);
        String generated = mapper.writeValueAsString(Map.of("explanations", List.of(
                Map.of("edgeIndex", 0, "explanation", "  " + minimum + "\n"),
                Map.of("edgeIndex", 1, "explanation", maximum),
                Map.of("edgeIndex", 2, "explanation", "x".repeat(39)),
                Map.of("edgeIndex", 3, "explanation", "x".repeat(241)),
                Map.of("edgeIndex", 9, "explanation", minimum))));
        String response = mapper.writeValueAsString(Map.of("candidates", List.of(
                Map.of("content", Map.of("parts", List.of(Map.of("text", generated)))))));
        explanationServer.expect(method(HttpMethod.POST)).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));

        List<GeminiClient.LinkContext> contexts = IntStream.range(0, 5)
                .mapToObj(index -> new GeminiClient.LinkContext(index, "Source", "Target", "Evidence"))
                .toList();
        assertThat(new GeminiClient(restClient, explanationRestClient, mapper, "test-key").explain("gemini-test", contexts))
                .containsExactlyInAnyOrderEntriesOf(Map.of(0, minimum, 1, maximum));
        explanationServer.verify();
    }

    @Test
    void handlesUpstreamErrorWithoutExposingKey(CapturedOutput output) {
        server.expect(method(HttpMethod.POST)).andRespond(withBadGateway()
                .header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-header-marker")
                .body("synthetic-body-marker https://private.invalid/path?key=synthetic-url-marker"));

        assertThatThrownBy(() -> new GeminiClient(restClient, explanationRestClient, new ObjectMapper(),
                "secret-key").rank("gemini-test", "Source", "Target", java.util.List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini request failed")
                .hasNoCause();
        assertThat(output.getAll()).contains("status=502, reason=UNKNOWN")
                .doesNotContain("secret-key", "synthetic-header-marker", "synthetic-body-marker",
                        "private.invalid", "synthetic-url-marker");
    }

    @Test
    void logsOnlyTheSanitizedCategoryForLocationErrors(CapturedOutput output) {
        server.expect(method(HttpMethod.POST)).andRespond(withBadRequest()
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"error": {"status": "FAILED_PRECONDITION",
                          "message": "User location is not supported for the API use. synthetic-body-marker",
                          "details": [{"reason": "SYNTHETIC_PRIVATE_REASON"}]}}
                        """));

        var client = new GeminiClient(restClient, explanationRestClient, new ObjectMapper(), "test-key");
        assertThatThrownBy(() -> client.rank("gemini-test", "Source", "Target", List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini request failed")
                .hasNoCause();
        assertThat(output.getAll()).contains("status=400, reason=LOCATION_UNSUPPORTED")
                .doesNotContain("User location is not supported", "synthetic-body-marker", "SYNTHETIC_PRIVATE_REASON");
        server.verify();
    }

    @Test
    void rejectsMalformedKeyBeforeCallingGemini(CapturedOutput output) {
        var client = new GeminiClient(restClient, explanationRestClient, new ObjectMapper(),
                "synthetic-invalid-key\nsecond-line");

        assertThatThrownBy(() -> client.rank("gemini-test", "Source", "Target", List.of("A"), 20))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini API is not configured")
                .hasNoCause();
        server.verify();
        assertThat(output.getAll()).doesNotContain("synthetic-invalid-key", "second-line");
    }

    @Test
    void logsTimeoutWithoutTheRequestUrlOrExceptionMessage(CapturedOutput output) {
        explanationServer.expect(method(HttpMethod.POST)).andRespond(request -> {
            throw new HttpTimeoutException("https://private.invalid/?key=synthetic-transport-marker");
        });
        var client = new GeminiClient(restClient, explanationRestClient, new ObjectMapper(), "test-key");

        assertThatThrownBy(() -> client.explain("gemini-test",
                List.of(new GeminiClient.LinkContext(0, "Source", "Target", "Evidence"))))
                .isInstanceOf(GeminiUpstreamException.class)
                .hasMessage("Gemini request timed out")
                .hasNoCause();
        assertThat(output.getAll()).contains("timeout=true")
                .doesNotContain("private.invalid", "synthetic-transport-marker", "HttpTimeoutException");
    }
}
