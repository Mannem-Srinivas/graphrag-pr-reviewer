package com.graphrag.reviewer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.graphrag.reviewer.dto.IndexingJobResponse;
import com.graphrag.reviewer.exception.ConflictException;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.persistence.IndexingCounts;
import com.graphrag.reviewer.persistence.JobStatus;
import com.graphrag.reviewer.service.RepositoryService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(RepositoryController.class)
class RepositoryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private RepositoryService repositoryService;

    @Test
    void acceptsIndexRequestWithLocationOfJobStatus() throws Exception {
        UUID jobId = UUID.randomUUID();
        given(repositoryService.startIndexing(any())).willReturn(new IndexingJobResponse(jobId, "acme~shop",
                JobStatus.PENDING, null, null, IndexingCounts.zero(), null, Instant.now(), null, null));

        mockMvc.perform(post("/api/repos/index").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"https://github.com/acme/shop\"}"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/repos/acme~shop/jobs/latest"))
                .andExpect(jsonPath("$.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void rejectsMissingUrlAndBadBranchAsProblemDetail() throws Exception {
        mockMvc.perform(post("/api/repos/index").contentType(MediaType.APPLICATION_JSON).content("{\"repoUrl\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"));
        mockMvc.perform(post("/api/repos/index").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"repoUrl\":\"acme/shop\",\"branch\":\"main; rm -rf\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mapsDomainErrors() throws Exception {
        given(repositoryService.startIndexing(any())).willThrow(new ConflictException("already running"));
        mockMvc.perform(post("/api/repos/index").contentType(MediaType.APPLICATION_JSON).content("{\"repoUrl\":\"acme/shop\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("already running"))
                .andExpect(jsonPath("$.correlationId").exists());

        given(repositoryService.latestJob("acme~none")).willThrow(new ResourceNotFoundException("no job"));
        mockMvc.perform(get("/api/repos/acme~none/jobs/latest"))
                .andExpect(status().isNotFound());
    }
}
