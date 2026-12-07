package com.graphrag.reviewer.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Metadata of one codebase-chat conversation. The messages themselves are stored by Spring AI's
 * {@code JdbcChatMemoryRepository} under the same id, so this table only adds what the memory store has
 * no column for: the repository the conversation is about and a title for the conversation list.
 */
@Entity
@Table(name = "chat_conversation")
public class ChatConversationEntity {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String repositoryId;

    @Column(nullable = false)
    private String title;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected ChatConversationEntity() {
    }

    public ChatConversationEntity(UUID id, String repositoryId, String title) {
        this.id = id;
        this.repositoryId = repositoryId;
        this.title = title;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    public void touch() {
        updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getRepositoryId() { return repositoryId; }
    public String getTitle() { return title; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
