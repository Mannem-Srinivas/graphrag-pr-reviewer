package com.graphrag.reviewer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * @param publish post the review to GitHub (also requires {@code app.review.publish-enabled=true});
 *                {@code false} stores it for the dashboard only
 */
public record ManualReviewRequest(@NotBlank String repoUrl, @Positive int prNumber, boolean publish) {
}
