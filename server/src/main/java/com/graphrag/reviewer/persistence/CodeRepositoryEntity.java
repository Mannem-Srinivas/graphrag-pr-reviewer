package com.graphrag.reviewer.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

/** A GitHub repository registered for indexing. Its id equals the {@code (:Repository)} node id. */
@Entity
@Table(name = "code_repository")
public class CodeRepositoryEntity {

    @Id
    private String id;

    @Column(nullable = false, unique = true)
    private String url;

    @Column(nullable = false)
    private String owner;

    @Column(nullable = false)
    private String name;

    private String defaultBranch;
    private Instant lastIndexedAt;
    private String lastCommitSha;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected CodeRepositoryEntity() {
    }

    public CodeRepositoryEntity(String id, String url, String owner, String name) {
        this.id = id;
        this.url = url;
        this.owner = owner;
        this.name = name;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void recordIndexed(String branch, String commitSha, Instant indexedAt) {
        this.defaultBranch = branch;
        this.lastCommitSha = commitSha;
        this.lastIndexedAt = indexedAt;
    }

    public String getId() { return id; }
    public String getUrl() { return url; }
    public String getOwner() { return owner; }
    public String getName() { return name; }
    public String getDefaultBranch() { return defaultBranch; }
    public Instant getLastIndexedAt() { return lastIndexedAt; }
    public String getLastCommitSha() { return lastCommitSha; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
