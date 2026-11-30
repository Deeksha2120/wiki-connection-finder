package com.example.wikiconnectionfinder.controller;

import java.util.List;

import com.example.wikiconnectionfinder.dto.RankedCandidate;
import com.example.wikiconnectionfinder.dto.RankingMetrics;
import com.example.wikiconnectionfinder.dto.RankingResponse;
import com.example.wikiconnectionfinder.exception.ApiExceptionHandler;
import com.example.wikiconnectionfinder.service.RankingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {RankingController.class, ApiExceptionHandler.class})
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
}
