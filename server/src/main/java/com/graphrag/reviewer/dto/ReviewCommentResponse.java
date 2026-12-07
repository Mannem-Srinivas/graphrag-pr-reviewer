package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.Severity;
import com.graphrag.reviewer.persistence.ReviewCommentEntity;

/** @param postedInline {@code false} when the comment was outside the diff and went into the review body */
public record ReviewCommentResponse(
        String filePath,
        int lineNumber,
        Severity severity,
        Category category,
        String issueDescription,
        String suggestedFix,
        boolean postedInline) {

    public static ReviewCommentResponse from(ReviewCommentEntity c) {
        return new ReviewCommentResponse(c.getFilePath(), c.getLineNumber(), c.getSeverity(), c.getCategory(),
                c.getIssueDescription(), c.getSuggestedFix(), c.isPostedInline());
    }
}
