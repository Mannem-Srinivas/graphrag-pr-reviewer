package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.PullRequestReviewResult;
import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.ai.Severity;

/** Renders review text for GitHub. Kept separate from posting so the format is unit-testable. */
final class ReviewMarkdown {

    /** GitHub's body limit is 65,536 characters; stay well below it. */
    static final int MAX_BODY_CHARS = 60_000;

    private ReviewMarkdown() {
    }

    static String body(PullRequestReviewResult result, PlannedReview plan, String model, boolean graphContext) {
        StringBuilder out = new StringBuilder();
        out.append("### GraphRAG review: risk **").append(result.riskScore()).append("**\n\n");
        out.append(result.overallSummary().strip()).append("\n\n");
        if (!result.impactedComponents().isEmpty()) {
            out.append("**Impacted components:** ")
                    .append(String.join(", ", result.impactedComponents().stream().map(c -> "`" + c + "`").toList()))
                    .append("\n\n");
        }
        if (!plan.moved().isEmpty()) {
            out.append("<details open><summary><b>").append(plan.moved().size())
                    .append(" finding(s) outside the changed lines</b></summary>\n\n");
            for (ReviewComment c : plan.moved()) {
                out.append("- `").append(c.filePath()).append(':').append(c.lineNumber()).append("` ")
                        .append(label(c)).append(' ').append(c.issueDescription().strip()).append('\n');
                if (hasFix(c)) {
                    out.append("  - Suggested fix: ").append(c.suggestedFix().strip().replace("\n", "\n    ")).append('\n');
                }
            }
            out.append("\n</details>\n\n");
        }
        if (result.comments().isEmpty()) {
            out.append("No specific issues found.\n\n");
        }
        out.append("<sub>Automated comment-only review by graphrag-pr-reviewer using `").append(model).append('`')
                .append(graphContext ? " with call-graph and semantic context" : " (repository not indexed: diff-only context)")
                .append(". It never approves or blocks a pull request; treat findings as suggestions.</sub>\n");
        return truncate(out.toString());
    }

    static String inlineComment(ReviewComment c) {
        StringBuilder out = new StringBuilder(label(c)).append(' ').append(c.issueDescription().strip());
        if (hasFix(c)) {
            out.append("\n\n**Suggested fix:** ").append(c.suggestedFix().strip());
        }
        return truncate(out.toString());
    }

    private static String label(ReviewComment c) {
        String icon = c.severity() == Severity.CRITICAL ? "🔴" : c.severity() == Severity.WARNING ? "🟠" : "🔵";
        return icon + " **" + c.severity() + " · " + c.category() + "**";
    }

    private static boolean hasFix(ReviewComment c) {
        return c.suggestedFix() != null && !c.suggestedFix().isBlank();
    }

    private static String truncate(String text) {
        return text.length() <= MAX_BODY_CHARS ? text : text.substring(0, MAX_BODY_CHARS) + "\n\n[truncated]";
    }
}
