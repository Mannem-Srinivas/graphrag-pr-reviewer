package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.persistence.ChatConversationEntity;
import java.time.Instant;
import java.util.UUID;

public record ChatConversationResponse(UUID id, String repositoryId, String title, Instant createdAt, Instant updatedAt) {

    public static ChatConversationResponse from(ChatConversationEntity c) {
        return new ChatConversationResponse(c.getId(), c.getRepositoryId(), c.getTitle(), c.getCreatedAt(), c.getUpdatedAt());
    }
}
