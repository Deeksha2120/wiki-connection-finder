package com.example.wikiconnectionfinder.controller;

import java.util.List;
import java.util.Map;

import com.example.wikiconnectionfinder.client.WikipediaClient;
import com.example.wikiconnectionfinder.dto.ConnectionExplanationsResponse;
import com.example.wikiconnectionfinder.dto.ConnectionPathArticle;
import com.example.wikiconnectionfinder.dto.ConnectionResponse;
import com.example.wikiconnectionfinder.dto.ConnectionStatus;
import com.example.wikiconnectionfinder.exception.ApiExceptionHandler;
import com.example.wikiconnectionfinder.exception.WikipediaRateLimitException;
import com.example.wikiconnectionfinder.service.ConnectionService;
import com.example.wikiconnectionfinder.service.AiGuidedConnectionService;
import com.example.wikiconnectionfinder.service.ConnectionDetailsService;
import com.example.wikiconnectionfinder.service.ConnectionExplanationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {ConnectionController.class, ApiExceptionHandler.class})
@Import(ConnectionDetailsService.class)
class ConnectionControllerTest {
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
                .thenThrow(new WikipediaRateLimitException(new RuntimeException("upstream 429")));

        mockMvc.perform(post("/api/wiki-con-finder/connections")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail")
                        .value("Wikipedia is rate limiting requests; please try again later"));
    }
}
