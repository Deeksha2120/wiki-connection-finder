package com.example.wikiconnectionfinder.controller;

import java.util.List;

import com.example.wikiconnectionfinder.dto.RankedCandidate;
import com.example.wikiconnectionfinder.dto.RankingMetrics;
import com.example.wikiconnectionfinder.dto.RankingResponse;
import com.example.wikiconnectionfinder.exception.ApiExceptionHandler;
import com.example.wikiconnectionfinder.exception.GeminiUpstreamException;
import com.example.wikiconnectionfinder.service.RankingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {RankingController.class, ApiExceptionHandler.class})
@ExtendWith(OutputCaptureExtension.class)
class RankingControllerTest {
    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RankingService rankingService;

    @Test
    void returnsRankedCandidatesAndMetrics() throws Exception {
        when(rankingService.rank(1, 2)).thenReturn(new RankingResponse(
                1, "Source", 2, "Target", false,
                List.of(new RankedCandidate(1, "Candidate")), false,
                new RankingMetrics(25, 1, 30, 50)));

        mockMvc.perform(post("/api/wiki-con-finder/rank")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rankedCandidates[0].rank").value(1))
                .andExpect(jsonPath("$.rankedCandidates[0].title").value("Candidate"))
                .andExpect(jsonPath("$.outgoingLinksTruncated").value(false))
                .andExpect(jsonPath("$.metrics.totalCandidates").value(25))
                .andExpect(jsonPath("$.metrics.geminiCallCount").value(1));
    }

    @Test
    void rejectsInvalidIds() throws Exception {
        mockMvc.perform(post("/api/wiki-con-finder/rank")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":0,\"targetPageId\":2}"))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicErrorsHideCredentialsAndUpstreamDetails(boolean upstream, CapturedOutput output) throws Exception {
        String sensitive = "https://private.invalid/path Authorization: Bearer synthetic-api-marker";
        RuntimeException failure = upstream
                ? new GeminiUpstreamException(sensitive, HttpStatus.SERVICE_UNAVAILABLE)
                : new IllegalArgumentException(sensitive);
        when(rankingService.rank(1, 2)).thenThrow(failure);

        var response = mockMvc.perform(post("/api/wiki-con-finder/rank?trace=true&message=true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":1,\"targetPageId\":2}"))
                .andExpect(status().is(upstream ? 503 : 400))
                .andExpect(jsonPath("$.detail").value(upstream
                        ? "Gemini is temporarily unavailable. Please try again."
                        : "Check the request and try again."))
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andReturn().getResponse();
        assertThat(response.getContentAsString()).doesNotContain("private.invalid", "Authorization", "synthetic-api-marker");
        assertThat(output.getAll()).doesNotContain("private.invalid", "Authorization: Bearer", "synthetic-api-marker");
    }

    @Test
    void malformedJsonDoesNotEchoInput(CapturedOutput output) throws Exception {
        mockMvc.perform(post("/api/wiki-con-finder/rank")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourcePageId\":\"synthetic-invalid-body\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Check the request and try again."));
        assertThat(output.getAll()).doesNotContain("synthetic-invalid-body");
    }
}
