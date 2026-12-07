package com.graphrag.reviewer.service;

import com.graphrag.reviewer.exception.ServiceBusyException;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.persistence.PullRequestReviewEntity;
import com.graphrag.reviewer.persistence.TriggerSource;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

/**
 * Records a {@code PENDING} review and hands it to the async worker.
 *
 * <p>The review row is committed <em>before</em> the task is queued, so the worker always finds it. If the
 * queue is full the review is marked {@code FAILED} straight away and the caller gets a 503, rather than
 * the request blocking or the review silently disappearing.
 */
@Service
public class ReviewSubmitter {

    private static final Logger log = LoggerFactory.getLogger(ReviewSubmitter.class);

    private final RepositoryService repositories;
    private final ReviewAuditService audit;
    private final ReviewWorker worker;

    public ReviewSubmitter(RepositoryService repositories, ReviewAuditService audit, ReviewWorker worker) {
        this.repositories = repositories;
        this.audit = audit;
        this.worker = worker;
    }

    public UUID submit(GitHubRepoRef repo, int prNumber, String title, String headSha, String deliveryId,
                       TriggerSource trigger, boolean publish) {
        repositories.ensureRegistered(repo);
        PullRequestReviewEntity review = audit.create(repo.repositoryId(), prNumber, title, headSha, deliveryId, trigger);
        try {
            worker.review(review.getId(), repo, prNumber, publish);
        } catch (TaskRejectedException e) {
            log.warn("Review queue full; rejected review of {}#{}", repo.fullName(), prNumber);
            audit.fail(review.getId(), "Review queue was full; redeliver the webhook or retry later", null, null, 0);
            throw new ServiceBusyException("Review queue is full; try again shortly");
        }
        log.info("Queued review {} for {}#{} ({})", review.getId(), repo.fullName(), prNumber, trigger);
        return review.getId();
    }
}
