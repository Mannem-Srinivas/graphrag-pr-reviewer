package com.graphrag.reviewer.service;

import com.graphrag.reviewer.config.AsyncConfig;
import com.graphrag.reviewer.github.GitHubRepoRef;
import java.util.UUID;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Runs reviews on the bounded {@code reviewExecutor}, off the HTTP thread.
 *
 * <p>GitHub expects a webhook response within 10 seconds, while a review (GitHub calls, retrieval,
 * Gemini with backoff) can take a minute. The executor's queue is bounded and rejects with
 * {@code AbortPolicy} instead of {@code CallerRunsPolicy}: running an overflow review on the request
 * thread would make GitHub time out and redeliver, multiplying the load exactly when the system is
 * saturated. The rejection surfaces as HTTP 503, is logged and recorded, and the delivery can be
 * redelivered from GitHub's UI later. The caller's MDC (correlation id) is copied to the worker thread.
 */
@Component
public class ReviewWorker {

    private final ReviewPipeline pipeline;

    public ReviewWorker(ReviewPipeline pipeline) {
        this.pipeline = pipeline;
    }

    @Async(AsyncConfig.REVIEW_EXECUTOR)
    public void review(UUID reviewId, GitHubRepoRef repo, int prNumber, boolean publish) {
        pipeline.execute(reviewId, repo, prNumber, publish);
    }
}
