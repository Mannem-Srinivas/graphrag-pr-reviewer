package com.graphrag.reviewer.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * One run of the repository indexer. State changes go through intent-revealing methods
 * ({@link #start}, {@link #succeed}, {@link #fail}) so status and timestamps can never disagree.
 */
@Entity
@Table(name = "indexing_job")
public class IndexingJobEntity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String repositoryId;

    private String branch;
    private String commitSha;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private JobStatus status;

    private int filesTotal;
    private int filesParsed;
    private int filesSkipped;
    private int classesCount;
    private int methodsCount;
    private int methodsEmbedded;
    private int callEdges;
    private int resolvedCallEdges;
    private String errorMessage;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant startedAt;
    private Instant finishedAt;

    protected IndexingJobEntity() {
    }

    public IndexingJobEntity(UUID id, String repositoryId, String branch) {
        this.id = id;
        this.repositoryId = repositoryId;
        this.branch = branch;
        this.status = JobStatus.PENDING;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }

    public void start(String resolvedBranch, String commitSha) {
        this.branch = resolvedBranch;
        this.commitSha = commitSha;
        this.status = JobStatus.RUNNING;
        this.startedAt = Instant.now();
    }

    public void succeed(IndexingCounts counts) {
        applyCounts(counts);
        this.status = JobStatus.SUCCEEDED;
        this.finishedAt = Instant.now();
    }

    public void fail(String message, IndexingCounts countsSoFar) {
        applyCounts(countsSoFar);
        this.errorMessage = message;
        this.status = JobStatus.FAILED;
        this.finishedAt = Instant.now();
    }

    private void applyCounts(IndexingCounts counts) {
        this.filesTotal = counts.filesTotal();
        this.filesParsed = counts.filesParsed();
        this.filesSkipped = counts.filesSkipped();
        this.classesCount = counts.classes();
        this.methodsCount = counts.methods();
        this.methodsEmbedded = counts.methodsEmbedded();
        this.callEdges = counts.callEdges();
        this.resolvedCallEdges = counts.resolvedCallEdges();
    }

    public UUID getId() { return id; }
    public String getRepositoryId() { return repositoryId; }
    public String getBranch() { return branch; }
    public String getCommitSha() { return commitSha; }
    public JobStatus getStatus() { return status; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }

    public IndexingCounts getCounts() {
        return new IndexingCounts(filesTotal, filesParsed, filesSkipped, classesCount, methodsCount,
                methodsEmbedded, callEdges, resolvedCallEdges);
    }
}
