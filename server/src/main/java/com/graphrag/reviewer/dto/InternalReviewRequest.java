package com.graphrag.reviewer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Manual review of a pull request, without a webhook. */
public record InternalReviewRequest(@NotBlank @Size(max = 300) String repoUrl, @Positive int prNumber) {
}
