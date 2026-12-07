package com.graphrag.reviewer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.dto.PageResponse;
import com.graphrag.reviewer.dto.ReviewGraphResponse;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.service.ReviewQueryService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ReviewController.class)
class ReviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReviewQueryService reviews;

    @Test
    void parsesFilters() throws Exception {
        given(reviews.search(eq("acme~shop"), eq(RiskLevel.HIGH), eq(Instant.parse("2026-01-01T00:00:00Z")), isNull(),
                eq(0), eq(20))).willReturn(new PageResponse<>(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get("/api/reviews").param("repositoryId", "acme~shop").param("risk", "HIGH")
                        .param("from", "2026-01-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        mockMvc.perform(get("/api/reviews").param("risk", "EXTREME")).andExpect(status().isBadRequest());
    }

    @Test
    void graphDropsDanglingLinksAndUnknownReviewIs404() throws Exception {
        UUID id = UUID.randomUUID();
        GraphNodeView seed = new GraphNodeView("a", GraphNodeKind.METHOD, "a", "A.a()", "A.java", 1, 2, ImpactRole.SEED);
        given(reviews.graph(id)).willReturn(ReviewGraphResponse.from(new ImpactSubgraph(List.of(seed),
                List.of(new GraphEdgeView("b", "a", "CALLS", true)), true)));
        given(reviews.get(any())).willThrow(new ResourceNotFoundException("Review not found"));

        mockMvc.perform(get("/api/reviews/{id}/graph", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes[0].role").value("SEED"))
                .andExpect(jsonPath("$.links").isEmpty())
                .andExpect(jsonPath("$.truncated").value(true));
        mockMvc.perform(get("/api/reviews/{id}", UUID.randomUUID())).andExpect(status().isNotFound());
    }
}
