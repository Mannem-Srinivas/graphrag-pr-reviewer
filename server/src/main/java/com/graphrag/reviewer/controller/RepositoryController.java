package com.graphrag.reviewer.controller;

import com.graphrag.reviewer.dto.IndexRepositoryRequest;
import com.graphrag.reviewer.dto.IndexingJobResponse;
import com.graphrag.reviewer.dto.RepositoryResponse;
import com.graphrag.reviewer.service.RepositoryService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/** Repository registration, asynchronous indexing and job polling. */
@RestController
@RequestMapping("/api/repos")
public class RepositoryController {

    private final RepositoryService repositoryService;

    public RepositoryController(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    /** Starts indexing and returns immediately with {@code 202 Accepted}; poll the Location for progress. */
    @PostMapping("/index")
    public ResponseEntity<IndexingJobResponse> index(@Valid @RequestBody IndexRepositoryRequest request) {
        IndexingJobResponse job = repositoryService.startIndexing(request);
        URI location = UriComponentsBuilder.fromPath("/api/repos/{id}/jobs/latest").build(job.repositoryId());
        return ResponseEntity.accepted().location(location).body(job);
    }

    @GetMapping
    public List<RepositoryResponse> list(@RequestParam(required = false) String owner) {
        if (owner != null) {
            return repositoryService.listRepositoriesByOwner(owner);
        }
        return repositoryService.listRepositories();
    }

    @GetMapping("/{repositoryId}")
    public RepositoryResponse get(@PathVariable String repositoryId) {
        return repositoryService.getRepository(repositoryId);
    }

    @GetMapping("/{repositoryId}/jobs/latest")
    public IndexingJobResponse latestJob(@PathVariable String repositoryId) {
        return repositoryService.latestJob(repositoryId);
    }
}
