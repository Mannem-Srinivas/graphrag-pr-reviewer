package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.ai.PullRequestReviewResult;
import java.util.List;

/**
 * Result of a dry-run review: what the model said plus how the context was assembled.
 *
 * @param changedMethods       graph methods mapped from the diff
 * @param estimatedPromptTokens approximate prompt size sent to Gemini
 * @param omittedContextItems  context items dropped to fit the token budget
 */
public record ReviewPreviewResponse(
        String repositoryId,
        int prNumber,
        String headSha,
        String model,
        int llmAttempts,
        long retrievalMs,
        long llmMs,
        int estimatedPromptTokens,
        int omittedContextItems,
        boolean repositoryIndexed,
        List<String> changedMethods,
        int impactedNodes,
        int semanticHits,
        PullRequestReviewResult result) {
}
