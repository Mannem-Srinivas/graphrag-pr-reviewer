package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.HybridRetriever;
import com.graphrag.reviewer.ai.ReviewContext;
import com.graphrag.reviewer.ai.ReviewGenerator;
import com.graphrag.reviewer.ai.ReviewGenerator.ReviewGeneration;
import com.graphrag.reviewer.ai.ReviewPromptBuilder;
import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.dto.ReviewPreviewResponse;
import com.graphrag.reviewer.github.GitHubClient;
import com.graphrag.reviewer.github.GitHubModels.PullRequest;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.graph.GraphNodeView;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Runs retrieval and generation for a pull request synchronously and returns the result without posting
 * or storing it. Useful for tuning prompts and checking retrieval quality on a real PR.
 */
@Service
public class ReviewPreviewService {

    private final GitHubClient gitHub;
    private final HybridRetriever retriever;
    private final ReviewPromptBuilder promptBuilder;
    private final ReviewGenerator generator;

    public ReviewPreviewService(GitHubClient gitHub, HybridRetriever retriever, ReviewPromptBuilder promptBuilder,
                                ReviewGenerator generator) {
        this.gitHub = gitHub;
        this.retriever = retriever;
        this.promptBuilder = promptBuilder;
        this.generator = generator;
    }

    public ReviewPreviewResponse preview(String repoUrl, int prNumber) {
        GitHubRepoRef repo = GitHubRepoRef.parse(repoUrl);
        PullRequest pr = gitHub.getPullRequest(repo, prNumber);
        List<PullRequestFile> files = gitHub.listPullRequestFiles(repo, prNumber);

        long started = System.nanoTime();
        ReviewContext context = retriever.retrieve(repo.repositoryId(), files);
        long retrievalMs = (System.nanoTime() - started) / 1_000_000;

        ReviewPrompt prompt = promptBuilder.build(repo.fullName(), prNumber, pr.title(), context);
        ReviewGeneration generation = generator.generate(prompt);

        return new ReviewPreviewResponse(repo.repositoryId(), prNumber, pr.head() == null ? null : pr.head().sha(),
                generation.model(), generation.attempts(), retrievalMs, generation.llmMillis(), prompt.estimatedTokens(),
                prompt.omittedItems(), context.repositoryIndexed(),
                context.changedMethods().stream().map(GraphNodeView::detail).toList(),
                context.impact().nodes().size(), context.semanticHits().size(), generation.result());
    }
}
