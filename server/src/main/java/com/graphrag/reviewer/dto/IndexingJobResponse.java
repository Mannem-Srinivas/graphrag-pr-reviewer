package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.persistence.IndexingCounts;
import com.graphrag.reviewer.persistence.IndexingJobEntity;
import com.graphrag.reviewer.persistence.JobStatus;
import java.time.Instant;
import java.util.UUID;

public record IndexingJobResponse(
        UUID jobId,
        String repositoryId,
        JobStatus status,
        String branch,
        String commitSha,
        IndexingCounts counts,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt) {

    public static IndexingJobResponse from(IndexingJobEntity job) {
        return new IndexingJobResponse(job.getId(), job.getRepositoryId(), job.getStatus(), job.getBranch(),
                job.getCommitSha(), job.getCounts(), job.getErrorMessage(), job.getCreatedAt(), job.getStartedAt(),
                job.getFinishedAt());
    }
}
