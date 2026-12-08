package com.graphrag.reviewer.service;

import com.graphrag.reviewer.dto.IndexRepositoryRequest;
import com.graphrag.reviewer.dto.IndexingJobResponse;
import com.graphrag.reviewer.dto.RepositoryResponse;
import com.graphrag.reviewer.exception.ConflictException;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.exception.ServiceBusyException;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.persistence.CodeRepositoryEntity;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import com.graphrag.reviewer.persistence.IndexingJobEntity;
import com.graphrag.reviewer.persistence.IndexingJobRepository;
import com.graphrag.reviewer.persistence.JobStatus;
import java.util.List;
import java.util.UUID;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

/**
 * Registers repositories and starts indexing jobs.
 *
 * <p>Only one job per repository may be pending or running. The check here gives a friendly 409, and
 * the partial unique index on {@code indexing_job} closes the race between two simultaneous requests.
 */
@Service
public class RepositoryService {

    private static final List<JobStatus> ACTIVE = List.of(JobStatus.PENDING, JobStatus.RUNNING);

    private final CodeRepositoryRepository repositories;
    private final IndexingJobRepository jobs;
    private final IndexingJobRunner runner;
    private final GraphTraversalRepository graph;

    public RepositoryService(CodeRepositoryRepository repositories, IndexingJobRepository jobs,
                             IndexingJobRunner runner, GraphTraversalRepository graph) {
        this.repositories = repositories;
        this.jobs = jobs;
        this.runner = runner;
        this.graph = graph;
    }

    public IndexingJobResponse startIndexing(IndexRepositoryRequest request) {
        GitHubRepoRef ref = GitHubRepoRef.parse(request.repoUrl());
        ensureRegistered(ref);
        if (jobs.existsByRepositoryIdAndStatusIn(ref.repositoryId(), ACTIVE)) {
            throw new ConflictException("An indexing job for " + ref.fullName() + " is already in progress");
        }
        String branch = request.branch() == null || request.branch().isBlank() ? null : request.branch().trim();
        IndexingJobEntity job = new IndexingJobEntity(UUID.randomUUID(), ref.repositoryId(), branch);
        try {
            job = jobs.saveAndFlush(job);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("An indexing job for " + ref.fullName() + " is already in progress");
        }
        try {
            runner.run(job.getId(), ref);
        } catch (TaskRejectedException e) {
            job.fail("Indexing queue is full; try again shortly", job.getCounts());
            jobs.save(job);
            throw new ServiceBusyException("Indexing queue is full; try again shortly");
        }
        return IndexingJobResponse.from(job);
    }

    /** Creates the repository row if needed (reviews reference it even before the first index). */
    public CodeRepositoryEntity ensureRegistered(GitHubRepoRef ref) {
        return repositories.findById(ref.repositoryId()).orElseGet(() -> {
            try {
                return repositories.saveAndFlush(
                        new CodeRepositoryEntity(ref.repositoryId(), ref.htmlUrl(), ref.owner(), ref.name()));
            } catch (DataIntegrityViolationException e) {
                return repositories.findById(ref.repositoryId()).orElseThrow(() -> e);
            }
        });
    }

    public List<RepositoryResponse> listRepositories() {
        return repositories.findAll(Sort.by("name")).stream().map(this::toResponse).toList();
    }

    /** Lists the registered repositories that belong to one GitHub owner. */
    public List<RepositoryResponse> listRepositoriesByOwner(String owner) {
        return repositories.findAll().stream()
                .filter(repo -> repo.getOwner().equals(owner))
                .map(this::toResponse)
                .toList();
    }

    public RepositoryResponse getRepository(String repositoryId) {
        return repositories.findById(repositoryId).map(this::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException("Repository " + repositoryId + " is not registered"));
    }

    public IndexingJobResponse latestJob(String repositoryId) {
        return jobs.findFirstByRepositoryIdOrderByCreatedAtDesc(repositoryId)
                .map(IndexingJobResponse::from)
                .orElseThrow(() -> new ResourceNotFoundException("No indexing job for repository " + repositoryId));
    }

    private RepositoryResponse toResponse(CodeRepositoryEntity repo) {
        IndexingJobResponse latest = jobs.findFirstByRepositoryIdOrderByCreatedAtDesc(repo.getId())
                .map(IndexingJobResponse::from).orElse(null);
        return RepositoryResponse.from(repo, latest, graph.stats(repo.getId()));
    }
}
