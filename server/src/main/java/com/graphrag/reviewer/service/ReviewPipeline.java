package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.HybridRetriever;
import com.graphrag.reviewer.ai.ReviewContext;
import com.graphrag.reviewer.ai.ReviewGenerationException;
import com.graphrag.reviewer.ai.ReviewGenerator;
import com.graphrag.reviewer.ai.ReviewGenerator.ReviewGeneration;
import com.graphrag.reviewer.ai.ReviewPromptBuilder;
import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubModels.PullRequest;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.service.ReviewPublisher.Publication;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * The end-to-end review of one pull request: fetch → retrieve (graph + vectors) → prompt → Gemini →
 * validate comment locations → post → audit. Every exit path leaves the review either
 * {@code COMPLETED} or {@code FAILED} with a reason, never stuck in {@code RUNNING}.
 */
@Service
public class ReviewPipeline {

    private static final Logger log = LoggerFactory.getLogger(ReviewPipeline.class);

    private final GitHubClient gitHub;
    private final HybridRetriever retriever;
    private final ReviewPromptBuilder promptBuilder;
    private final ReviewGenerator generator;
    private final ReviewCommentPlanner planner;
    private final ReviewPublisher publisher;
    private final ReviewAuditService audit;
    private final ReviewProperties properties;

    public ReviewPipeline(GitHubClient gitHub, HybridRetriever retriever, ReviewPromptBuilder promptBuilder,
                          ReviewGenerator generator, ReviewCommentPlanner planner, ReviewPublisher publisher,
                          ReviewAuditService audit, ReviewProperties properties) {
        this.gitHub = gitHub;
        this.retriever = retriever;
        this.promptBuilder = promptBuilder;
        this.generator = generator;
        this.planner = planner;
        this.publisher = publisher;
        this.audit = audit;
        this.properties = properties;
    }

    public void execute(UUID reviewId, GitHubRepoRef repo, int prNumber, boolean publish) {
        long started = System.nanoTime();
        Integer attempts = null;
        try {
            PullRequest pr = gitHub.getPullRequest(repo, prNumber);
            String headSha = pr.head() == null ? null : pr.head().sha();
            audit.markRunning(reviewId, pr.title(), headSha);

            List<PullRequestFile> files = gitHub.listPullRequestFiles(repo, prNumber);
            long retrievalStarted = System.nanoTime();
            ReviewContext context = retriever.retrieve(repo.repositoryId(), files);
            audit.recordRetrieval(reviewId, context.impact(), context.changedMethods().size(), millisSince(retrievalStarted));

            ReviewPrompt prompt = promptBuilder.build(repo.fullName(), prNumber, pr.title(), context);
            log.info("Reviewing {}#{}: {} files, {} changed methods, {} graph nodes, ~{} prompt tokens ({} items omitted)",
                    repo.fullName(), prNumber, files.size(), context.changedMethods().size(),
                    context.impact().nodes().size(), prompt.estimatedTokens(), prompt.omittedItems());
            ReviewGeneration generation = generator.generate(prompt);
            attempts = generation.attempts();

            PlannedReview plan = planner.plan(generation.result().comments(), context.diffs(), properties.maxInlineComments());
            Publication publication = publish
                    ? publisher.publish(repo, prNumber, headSha, generation.result(), plan, generation.model(),
                            context.repositoryIndexed())
                    : Publication.notPublished(plan);

            audit.complete(reviewId, generation.result(), publication.plan(), generation.model(), generation.attempts(),
                    generation.llmMillis(), millisSince(started), publication.reviewId(), publication.htmlUrl());
            log.info("Review {} completed: risk {}, {} inline / {} body comments, published={}", reviewId,
                    generation.result().riskScore(), publication.plan().inline().size(), publication.plan().moved().size(),
                    publication.reviewId() != null);
        } catch (ReviewGenerationException e) {
            log.warn("Review {} failed: {}", reviewId, e.getMessage());
            audit.fail(reviewId, e.getMessage(), properties.model(), e.attempts(), millisSince(started));
        } catch (RuntimeException e) {
            log.error("Review {} failed", reviewId, e);
            audit.fail(reviewId, e.getMessage(), properties.model(), attempts, millisSince(started));
        }
    }

    private static long millisSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
