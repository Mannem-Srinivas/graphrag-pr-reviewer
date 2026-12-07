package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.PullRequestReviewResult;
import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.persistence.PullRequestReviewEntity;
import com.graphrag.reviewer.persistence.PullRequestReviewRepository;
import com.graphrag.reviewer.persistence.ReviewCommentEntity;
import com.graphrag.reviewer.persistence.TriggerSource;
import com.graphrag.reviewer.persistence.WebhookDeliveryRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Short, separate transactions around each step of a review.
 *
 * <p>The review pipeline spends seconds to minutes in GitHub and Gemini calls; holding one database
 * transaction (and connection) across them would exhaust the pool under load and lose all progress on a
 * crash. Instead each state change commits on its own, so the dashboard shows {@code RUNNING} while the
 * model is thinking and a failure is recorded even if the process dies afterwards.
 */
@Service
public class ReviewAuditService {

    private final PullRequestReviewRepository reviews;
    private final WebhookDeliveryRepository deliveries;

    public ReviewAuditService(PullRequestReviewRepository reviews, WebhookDeliveryRepository deliveries) {
        this.reviews = reviews;
        this.deliveries = deliveries;
    }

    @Transactional
    public PullRequestReviewEntity create(String repositoryId, int prNumber, String title, String headSha,
                                          String deliveryId, TriggerSource trigger) {
        return reviews.save(new PullRequestReviewEntity(UUID.randomUUID(), repositoryId, prNumber, title, headSha,
                deliveryId, trigger));
    }

    @Transactional
    public void markRunning(UUID reviewId, String title, String headSha) {
        PullRequestReviewEntity review = load(reviewId);
        review.markRunning();
        review.recordPullRequest(title, headSha);
    }

    @Transactional
    public void recordRetrieval(UUID reviewId, ImpactSubgraph snapshot, int changedMethods, long retrievalMillis) {
        load(reviewId).recordRetrieval(snapshot, changedMethods, retrievalMillis);
    }

    @Transactional
    public void complete(UUID reviewId, PullRequestReviewResult result, PlannedReview posted, String model,
                         int attempts, long llmMillis, long totalMillis, Long githubReviewId, String githubReviewUrl) {
        PullRequestReviewEntity review = load(reviewId);
        for (ReviewComment c : posted.inline()) {
            review.addComment(toEntity(c, true));
        }
        for (ReviewComment c : posted.moved()) {
            review.addComment(toEntity(c, false));
        }
        review.complete(result.riskScore(), result.overallSummary(), result.impactedComponents(), model, attempts,
                llmMillis, totalMillis);
        review.recordPublication(githubReviewId, githubReviewUrl);
        if (review.getDeliveryId() != null) {
            deliveries.findById(review.getDeliveryId()).ifPresent(d -> d.markProcessed());
        }
    }

    @Transactional
    public void fail(UUID reviewId, String message, String model, Integer attempts, long totalMillis) {
        PullRequestReviewEntity review = load(reviewId);
        review.fail(truncate(message), model, attempts, totalMillis);
        if (review.getDeliveryId() != null) {
            deliveries.findById(review.getDeliveryId()).ifPresent(d -> d.markFailed(truncate(message)));
        }
    }

    private PullRequestReviewEntity load(UUID reviewId) {
        return reviews.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Review " + reviewId + " not found"));
    }

    private static ReviewCommentEntity toEntity(ReviewComment c, boolean inline) {
        return new ReviewCommentEntity(c.filePath(), c.lineNumber(), c.severity(), c.category(), c.issueDescription(),
                c.suggestedFix(), inline);
    }

    private static String truncate(String message) {
        if (message == null) {
            return "unknown error";
        }
        return message.length() > 2000 ? message.substring(0, 2000) : message;
    }
}
