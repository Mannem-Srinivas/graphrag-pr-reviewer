package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.persistence.PullRequestReviewEntity;
import com.graphrag.reviewer.persistence.ReviewStatus;
import com.graphrag.reviewer.persistence.TriggerSource;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One row of the review list (no comments, no graph). */
public record ReviewSummaryResponse(
        UUID id,
        String repositoryId,
        int prNumber,
        String prTitle,
        String headSha,
        TriggerSource triggerSource,
        ReviewStatus status,
        RiskLevel riskLevel,
        String overallSummary,
        List<String> impactedComponents,
        String modelName,
        String githubReviewUrl,
        Integer changedMethodsCount,
        Long totalMs,
        String errorMessage,
        Instant createdAt,
        Instant completedAt) {

    public static ReviewSummaryResponse from(PullRequestReviewEntity r) {
        return new ReviewSummaryResponse(r.getId(), r.getRepositoryId(), r.getPrNumber(), r.getPrTitle(), r.getHeadSha(),
                r.getTriggerSource(), r.getStatus(), r.getRiskLevel(), r.getOverallSummary(), r.getImpactedComponents(),
                r.getModelName(), r.getGithubReviewUrl(), r.getChangedMethodsCount(), r.getTotalMs(),
                r.getErrorMessage(), r.getCreatedAt(), r.getCompletedAt());
    }
}
