package com.graphrag.reviewer.dto;

import jakarta.validation.constraints.NotBlank;
import java.util.UUID;

/** @param conversationId omit to start a new conversation; its id is returned in the first SSE event */
public record ChatRequest(@NotBlank String repoId, UUID conversationId, @NotBlank String message) {
}
