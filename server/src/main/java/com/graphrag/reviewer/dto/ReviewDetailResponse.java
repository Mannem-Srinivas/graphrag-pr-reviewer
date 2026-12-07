package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.persistence.PullRequestReviewEntity;
import java.util.List;

/** A review with its comments and timing breakdown. */
public record ReviewDetailResponse(
        ReviewSummaryResponse review,
        Integer llmAttempts,
        Long retrievalMs,
        Long llmMs,
        Long githubReviewId,
        List<ReviewCommentResponse> comments) {

    public static ReviewDetailResponse from(PullRequestReviewEntity r) {
        return new ReviewDetailResponse(ReviewSummaryResponse.from(r), r.getLlmAttempts(), r.getRetrievalMs(),
                r.getLlmMs(), r.getGithubReviewId(), r.getComments().stream().map(ReviewCommentResponse::from).toList());
    }
}
