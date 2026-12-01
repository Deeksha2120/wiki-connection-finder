package com.example.wikiconnectionfinder.controller;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ArticleExplored;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse;
import com.example.wikiconnectionfinder.dto.ConnectionPathArticle;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.dto.ConnectionStatus;
import com.example.wikiconnectionfinder.exception.ApiExceptionHandler;
import com.example.wikiconnectionfinder.exception.WikipediaRateLimitException;
import com.example.wikiconnectionfinder.exception.WikipediaUpstreamException;
import com.example.wikiconnectionfinder.service.ConnectionService;
import com.example.wikiconnectionfinder.service.AiGuidedConnectionService;
import com.example.wikiconnectionfinder.service.ConnectionDetailsService;
import com.example.wikiconnectionfinder.service.ConnectionExplanationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ConnectionController.class, ApiExceptionHandler.class}, properties = {
        "spring.task.execution.pool.core-size=2",
        "spring.task.execution.pool.max-size=2",
        "spring.task.execution.pool.queue-capacity=0",
        "app.cors.allowed-origins=https://wikilink-test.vercel.app, https://preview-test.vercel.app/"
})
@Import(ConnectionDetailsService.class)
@ExtendWith(OutputCaptureExtension.class)
class ConnectionControllerTest {
    private static final String FRONTEND_ORIGIN = "https://wikilink-test.vercel.app";
    private static final String STREAM_PATH = "/api/wiki-con-finder/connections/stream";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ConnectionService connectionService;

    @MockitoBean
    private AiGuidedConnectionService aiGuidedConnectionService;

    @MockitoBean
    private WikipediaClient wikipediaClient;

    @MockitoBean
    private ConnectionExplanationService explanationService;

    @Test
    void acceptsCorsPreflightForConfiguredFrontend() throws Exception {
        mockMvc.perform(options(STREAM_PATH)
                        .header(HttpHeaders.ORIGIN, "https://preview-test.vercel.app")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type, accept"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://preview-test.vercel.app"))
                .andExpect(header().exists(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void rejectsCorsPreflightForUnlistedFrontend() throws Exception {
        mockMvc.perform(options(STREAM_PATH)
                        .header(HttpHeaders.ORIGIN, "https://other.vercel.app")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void returnsServiceUnavailableWhenStreamingWorkersAreBusy() throws Exception {
        CountDownLatch activeSearches = new CountDownLatch(2);
        CountDownLatch finishSearches = new CountDownLatch(1);
        when(connectionService.findConnection(eq(1L), eq(2L), any())).thenAnswer(invocation -> {
            activeSearches.countDown();
            assertThat(finishSearches.await(5, TimeUnit.SECONDS)).isTrue();
            return new ConnectionResponse(ConnectionStatus.NOT_FOUND, null, List.of(), null, 0, true);
        });

        var searchRequest = post("/api/wiki-con-finder/connections/stream")
                .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_PROBLEM_JSON)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourcePageId\":1,\"targetPageId\":2}");
        try {
            var first = mockMvc.perform(searchRequest).andExpect(request().asyncStarted()).andReturn();
            var second = mockMvc.perform(searchRequest).andExpect(request().asyncStarted()).andReturn();
            assertThat(activeSearches.await(5, TimeUnit.SECONDS)).isTrue();

            mockMvc.perform(searchRequest)
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(request().asyncNotStarted())
                    .andExpect(jsonPath("$.detail").value("The service is busy. Please try again shortly."));
            finishSearches.countDown();
            first.getAsyncResult(5000);
            second.getAsyncResult(5000);
        } finally {
            finishSearches.countDown();
        }
    }

    @Test
    void returnsConnectionResponse() throws Exception {
        when(wikipediaClient.getArticleDescriptions(List.of(1L, 2L))).thenReturn(Map.of(1L, "An article"));
        when(connectionService.findConnection(1, 2)).thenReturn(new ConnectionResponse(ConnectionStatus.FOUND,
                null,
                List.of(new ConnectionPathArticle(1, "Source"), new ConnectionPathArticle(2, "Target")),
                1, 1, true));

        mockMvc.perform(post("/api/wiki-con-finder/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FOUND"))
                .andExpect(jsonPath("$.limitReason").isEmpty())
                .andExpect(jsonPath("$.path[1].pageId").value(2))
                .andExpect(jsonPath("$.path[0].description").value("An article"))
                .andExpect(jsonPath("$.path[1].description").isEmpty())
                .andExpect(jsonPath("$.degrees").value(1))
                .andExpect(jsonPath("$.shortestPathGuaranteed").value(true));
    }

    @Test
    void returnsDirectedEdgeExplanations() throws Exception {
        when(explanationService.explain(List.of(1L, 2L))).thenReturn(new ConnectionExplanationsResponse(List.of(
                new ConnectionExplanationsResponse.Edge(1, 2, "Explanation", "Evidence", "https://en.wikipedia.org/?curid=1"))));

        mockMvc.perform(post("/api/wiki-con-finder/connections/explain")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pageIds\":[1,2]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.explanations[0].fromPageId").value(1))
                .andExpect(jsonPath("$.explanations[0].toPageId").value(2))
                .andExpect(jsonPath("$.explanations[0].explanation").value("Explanation"));
    }

    @Test
    void rejectsInvalidIds() throws Exception {
        mockMvc.perform(post("/api/wiki-con-finder/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":0,\"targetPageId\":2}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void routesAiGuidedRequestsToAiService() throws Exception {
        when(aiGuidedConnectionService.findConnection(1, 2)).thenReturn(new ConnectionResponse(
                ConnectionStatus.NOT_FOUND, null, List.of(), null, 3, false));

        mockMvc.perform(post("/api/wiki-con-finder/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2,\"aiGuided\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_FOUND"))
                .andExpect(jsonPath("$.expandedArticles").value(3))
                .andExpect(jsonPath("$.shortestPathGuaranteed").value(false));
    }

    @Test
    void returnsServiceUnavailableForWikipediaRateLimit() throws Exception {
        when(connectionService.findConnection(1, 2))
                .thenThrow(new WikipediaRateLimitException());

        mockMvc.perform(post("/api/wiki-con-finder/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail")
                        .value("Wikipedia is rate limiting requests; please try again later"));
    }

    @Test
    void streamsExploredArticlesBeforeTheEnrichedResult() throws Exception {
        CountDownLatch progressSent = new CountDownLatch(1);
        CountDownLatch finishSearch = new CountDownLatch(1);
        when(wikipediaClient.getArticleDescriptions(List.of(1L, 2L))).thenReturn(Map.of(1L, "An article"));
        when(aiGuidedConnectionService.findConnection(eq(1L), eq(2L), any())).thenAnswer(invocation -> {
            Consumer<ArticleExplored> progress = invocation.getArgument(2);
            progress.accept(new ArticleExplored("Source", 1));
            progressSent.countDown();
            assertThat(finishSearch.await(5, TimeUnit.SECONDS)).isTrue();
            return new ConnectionResponse(ConnectionStatus.FOUND, null,
                    List.of(new ConnectionPathArticle(1, "Source"), new ConnectionPathArticle(2, "Target")),
                    1, 1, false);
        });

        var stream = mockMvc.perform(post("/api/wiki-con-finder/connections/stream")
                        .header(HttpHeaders.ORIGIN, FRONTEND_ORIGIN)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2,\"aiGuided\":true}"))
                .andExpect(request().asyncStarted())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, FRONTEND_ORIGIN))
                .andReturn();

        try {
            assertThat(progressSent.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stream.getResponse().getContentAsString())
                    .contains("event:ARTICLE_EXPLORED").doesNotContain("event:SEARCH_COMPLETED");
        } finally {
            finishSearch.countDown();
        }
        stream.getAsyncResult(5000);
        String body = mockMvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn().getResponse().getContentAsString();
        assertThat(body.lines().toList()).containsSubsequence("event:ARTICLE_EXPLORED", "event:SEARCH_COMPLETED");
        assertThat(body).contains("\"title\":\"Source\"", "\"expandedArticles\":1",
                "\"status\":\"FOUND\"", "\"description\":\"An article\"");
    }

    @Test
    void streamsUpstreamErrorsAfterProgress() throws Exception {
        when(connectionService.findConnection(eq(1L), eq(2L), any())).thenAnswer(invocation -> {
            Consumer<ArticleExplored> progress = invocation.getArgument(2);
            progress.accept(new ArticleExplored("Source", 1));
            throw new WikipediaRateLimitException();
        });

        var stream = mockMvc.perform(post("/api/wiki-con-finder/connections/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(request().asyncStarted()).andReturn();

        stream.getAsyncResult(5000);
        String body = mockMvc.perform(asyncDispatch(stream)).andReturn().getResponse().getContentAsString();
        assertThat(body.lines().toList()).containsSubsequence("event:ARTICLE_EXPLORED", "event:SEARCH_ERROR");
        assertThat(body).contains("Wikipedia is rate limiting requests; please try again later");
    }

    @Test
    void rejectsInvalidIdsBeforeOpeningStream() throws Exception {
        mockMvc.perform(post("/api/wiki-con-finder/connections/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_PROBLEM_JSON)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":0,\"targetPageId\":2}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("sourcePageId must be positive"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void streamErrorsHideUpstreamDetailsAndUnexpectedExceptions(boolean upstream, CapturedOutput output) throws Exception {
        String sensitive = "https://private.invalid/path Authorization: Bearer synthetic-sse-marker";
        when(connectionService.findConnection(eq(1L), eq(2L), any())).thenAnswer(invocation -> {
            Consumer<ArticleExplored> progress = invocation.getArgument(2);
            progress.accept(new ArticleExplored("Source", 1));
            throw upstream ? new WikipediaUpstreamException(sensitive) : new IllegalStateException(sensitive);
        });

        var stream = mockMvc.perform(post("/api/wiki-con-finder/connections/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(request().asyncStarted()).andReturn();
        stream.getAsyncResult(5000);

        String body = mockMvc.perform(asyncDispatch(stream)).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("event:SEARCH_ERROR", upstream ? "Wikipedia request failed"
                        : "The service could not complete the request. Please try again.")
                .doesNotContain("private.invalid", "Authorization", "synthetic-sse-marker", "IllegalStateException");
        assertThat(output.getAll()).doesNotContain("private.invalid", "Authorization: Bearer", "synthetic-sse-marker");
    }
}
