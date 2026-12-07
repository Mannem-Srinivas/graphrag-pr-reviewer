package com.graphrag.reviewer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.PullRequestReviewResult;
import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.ai.Severity;
import com.graphrag.reviewer.github.GitHubApiException;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubModels.CreateReview;
import com.graphrag.reviewer.github.GitHubModels.CreatedReview;
import com.graphrag.reviewer.github.GitHubRepoRef;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ReviewPublisherTest {

    private final GitHubClient gitHub = mock(GitHubClient.class);
    private final ReviewPublisher publisher = new ReviewPublisher(gitHub);
    private final GitHubRepoRef repo = GitHubRepoRef.parse("acme/shop");
    private final ReviewComment inline = new ReviewComment("A.java", 3, Severity.CRITICAL, Category.SECURITY,
            "SQL built from user input", "Use a bound parameter");
    private final ReviewComment outside = new ReviewComment("B.java", 90, Severity.INFO, Category.MAINTAINABILITY,
            "Caller should be updated", "");
    private final PullRequestReviewResult result = new PullRequestReviewResult("Adds search.", RiskLevel.HIGH,
            List.of("SearchService"), List.of(inline, outside));
    private final PlannedReview plan = new PlannedReview(List.of(inline), List.of(outside));

    @Test
    void postsOneCommentOnlyReviewWithInlineAndBodyFindings() {
        when(gitHub.createReview(eq(repo), eq(7), any())).thenReturn(new CreatedReview(42, "https://github.com/r/42"));

        ReviewPublisher.Publication publication = publisher.publish(repo, 7, "abc", result, plan, "gemini", true);

        ArgumentCaptor<CreateReview> sent = ArgumentCaptor.forClass(CreateReview.class);
        verify(gitHub).createReview(eq(repo), eq(7), sent.capture());
        CreateReview review = sent.getValue();
        assertThat(review.event()).isEqualTo("COMMENT");
        assertThat(review.commitId()).isEqualTo("abc");
        assertThat(review.comments()).singleElement().satisfies(c -> {
            assertThat(c.path()).isEqualTo("A.java");
            assertThat(c.line()).isEqualTo(3);
            assertThat(c.side()).isEqualTo("RIGHT");
            assertThat(c.body()).contains("CRITICAL · SECURITY", "Use a bound parameter");
        });
        assertThat(review.body()).contains("risk **HIGH**", "`SearchService`", "`B.java:90`", "never approves");
        assertThat(publication.reviewId()).isEqualTo(42L);
        assertThat(publication.plan()).isEqualTo(plan);
    }

    @Test
    void fallsBackToBodyOnlyReviewWhenGitHubRejectsInlineComments() {
        when(gitHub.createReview(eq(repo), eq(7), any()))
                .thenThrow(new GitHubApiException(422, "Unprocessable"))
                .thenReturn(new CreatedReview(43, "u"));

        ReviewPublisher.Publication publication = publisher.publish(repo, 7, "abc", result, plan, "gemini", true);

        ArgumentCaptor<CreateReview> sent = ArgumentCaptor.forClass(CreateReview.class);
        verify(gitHub, times(2)).createReview(eq(repo), eq(7), sent.capture());
        assertThat(sent.getAllValues().get(1).comments()).isNullOrEmpty();
        assertThat(sent.getAllValues().get(1).body()).contains("`A.java:3`", "`B.java:90`");
        assertThat(publication.plan().inline()).isEmpty();
        assertThat(publication.plan().moved()).hasSize(2);
    }

    @Test
    void doesNotRetryOtherErrors() {
        when(gitHub.createReview(eq(repo), eq(7), any())).thenThrow(new GitHubApiException(403, "Forbidden"));

        assertThatThrownBy(() -> publisher.publish(repo, 7, "abc", result, plan, "gemini", false))
                .isInstanceOf(GitHubApiException.class);
        verify(gitHub, times(1)).createReview(any(), anyInt(), any());
    }
}
