package com.graphrag.reviewer.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.HybridRetriever;
import com.graphrag.reviewer.ai.PullRequestReviewResult;
import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.ai.ReviewContext;
import com.graphrag.reviewer.ai.ReviewGenerationException;
import com.graphrag.reviewer.ai.ReviewGenerator;
import com.graphrag.reviewer.ai.ReviewGenerator.ReviewGeneration;
import com.graphrag.reviewer.ai.ReviewPromptBuilder;
import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.ai.RiskLevel;
import com.graphrag.reviewer.ai.Severity;
import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubModels.GitRef;
import com.graphrag.reviewer.github.GitHubModels.PullRequest;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.parser.UnifiedDiffParser;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ReviewPipelineTest {

    private final GitHubClient gitHub = mock(GitHubClient.class);
    private final HybridRetriever retriever = mock(HybridRetriever.class);
    private final ReviewPromptBuilder promptBuilder = mock(ReviewPromptBuilder.class);
    private final ReviewGenerator generator = mock(ReviewGenerator.class);
    private final ReviewPublisher publisher = mock(ReviewPublisher.class);
    private final ReviewAuditService audit = mock(ReviewAuditService.class);
    private final ReviewPipeline pipeline = new ReviewPipeline(gitHub, retriever, promptBuilder, generator,
            new ReviewCommentPlanner(), publisher, audit,
            new ReviewProperties("gemini-x", 12000, 6000, 3, 3, Duration.ofSeconds(1), 25, true, false));

    private final GitHubRepoRef repo = GitHubRepoRef.parse("acme/shop");
    private final UUID reviewId = UUID.randomUUID();
    private final PullRequestFile file = new PullRequestFile("A.java", "modified", 1, 0, "@@ -1,1 +1,2 @@\n a\n+b", null);
    private final ReviewComment onDiff = new ReviewComment("A.java", 2, Severity.WARNING, Category.BUG, "x", "y");
    private final ReviewComment offDiff = new ReviewComment("A.java", 50, Severity.INFO, Category.BUG, "z", "");
    private final PullRequestReviewResult result = new PullRequestReviewResult("ok", RiskLevel.LOW, List.of(),
            List.of(onDiff, offDiff));

    @BeforeEach
    void setUp() {
        when(gitHub.getPullRequest(repo, 7)).thenReturn(new PullRequest(7, "Title", "open", new GitRef("f", "sha1"), null));
        when(gitHub.listPullRequestFiles(repo, 7)).thenReturn(List.of(file));
        ReviewContext context = new ReviewContext(repo.repositoryId(), List.of(file),
                Map.of("A.java", new UnifiedDiffParser().parse(file.patch())), List.of(), ImpactSubgraph.empty(),
                Map.of(), List.of(), true);
        when(retriever.retrieve(repo.repositoryId(), List.of(file))).thenReturn(context);
        when(promptBuilder.build(any(), anyInt(), any(), any())).thenReturn(new ReviewPrompt("s", "u", 10, 0));
    }

    @Test
    void validatesCommentsPublishesAndAudits() {
        when(generator.generate(any())).thenReturn(new ReviewGeneration(result, "gemini-x", 1, 100));
        PlannedReview expected = new PlannedReview(List.of(onDiff), List.of(offDiff));
        when(publisher.publish(repo, 7, "sha1", result, expected, "gemini-x", true))
                .thenReturn(new ReviewPublisher.Publication(99L, "url", expected));

        pipeline.execute(reviewId, repo, 7, true);

        verify(audit).markRunning(reviewId, "Title", "sha1");
        verify(audit).recordRetrieval(eq(reviewId), any(), eq(0), anyLong());
        verify(audit).complete(eq(reviewId), eq(result), eq(expected), eq("gemini-x"), eq(1), eq(100L), anyLong(),
                eq(99L), eq("url"));
    }

    @Test
    void dryRunStoresWithoutPosting() {
        when(generator.generate(any())).thenReturn(new ReviewGeneration(result, "gemini-x", 1, 100));

        pipeline.execute(reviewId, repo, 7, false);

        verify(publisher, never()).publish(any(), anyInt(), any(), any(), any(), any(), anyBoolean());
        verify(audit).complete(eq(reviewId), eq(result), any(), any(), anyInt(), anyLong(), anyLong(), isNull(), isNull());
    }

    @Test
    void recordsGenerationFailure() {
        when(generator.generate(any())).thenThrow(new ReviewGenerationException("quota", 2, null));

        pipeline.execute(reviewId, repo, 7, true);

        verify(audit).fail(eq(reviewId), eq("quota"), eq("gemini-x"), eq(2), anyLong());
        verify(audit, never()).complete(any(), any(), any(), any(), anyInt(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void recordsUnexpectedFailures() {
        when(gitHub.getPullRequest(repo, 7)).thenThrow(new IllegalStateException("boom"));

        pipeline.execute(reviewId, repo, 7, true);

        verify(audit).fail(eq(reviewId), anyString(), any(), isNull(), anyLong());
    }
}
