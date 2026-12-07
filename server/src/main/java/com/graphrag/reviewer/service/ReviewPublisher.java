package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.PullRequestReviewResult;
import com.graphrag.reviewer.github.GitHubApiException;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubModels.CreateReview;
import com.graphrag.reviewer.github.GitHubModels.CreatedReview;
import com.graphrag.reviewer.github.GitHubModels.ReviewComment;
import com.graphrag.reviewer.github.GitHubRepoRef;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Posts a validated review to GitHub as a single {@code COMMENT} review (never approve or request
 * changes: an AI reviewer should inform humans, not gate merges).
 *
 * <p>One review with all inline comments, instead of one comment per finding, means one notification
 * for the author and one API call against the rate limit. If GitHub still answers 422 (for example the
 * PR received a new push and a line moved), the review is re-sent once with every finding in the body,
 * so the author still gets the feedback.
 */
@Component
public class ReviewPublisher {

    private static final Logger log = LoggerFactory.getLogger(ReviewPublisher.class);

    /** Outcome of publishing; {@code plan} is what was actually posted (it may be the all-in-body fallback). */
    public record Publication(Long reviewId, String htmlUrl, PlannedReview plan) {

        static Publication notPublished(PlannedReview plan) {
            return new Publication(null, null, plan);
        }
    }

    private final GitHubClient gitHub;

    public ReviewPublisher(GitHubClient gitHub) {
        this.gitHub = gitHub;
    }

    public Publication publish(GitHubRepoRef repo, int prNumber, String headSha, PullRequestReviewResult result,
                               PlannedReview plan, String model, boolean graphContext) {
        try {
            return post(repo, prNumber, headSha, result, plan, model, graphContext);
        } catch (GitHubApiException e) {
            if (e.status() != 422 || plan.inline().isEmpty()) {
                throw e;
            }
            log.warn("GitHub rejected {} inline comments (422); re-posting with all findings in the review body",
                    plan.inline().size());
            return post(repo, prNumber, headSha, result, plan.allInBody(), model, graphContext);
        }
    }

    private Publication post(GitHubRepoRef repo, int prNumber, String headSha, PullRequestReviewResult result,
                             PlannedReview plan, String model, boolean graphContext) {
        List<ReviewComment> inline = plan.inline().stream()
                .map(c -> ReviewComment.right(c.filePath(), c.lineNumber(), ReviewMarkdown.inlineComment(c)))
                .toList();
        String body = ReviewMarkdown.body(result, plan, model, graphContext);
        CreatedReview created = gitHub.createReview(repo, prNumber, CreateReview.comment(headSha, body, inline));
        log.info("Posted review {} on {}#{} ({} inline, {} in body)", created.id(), repo.fullName(), prNumber,
                inline.size(), plan.moved().size());
        return new Publication(created.id(), created.htmlUrl(), plan);
    }
}
