package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.ReviewComment;
import java.util.List;

/**
 * A review split into what can be posted inline and what must go into the review body.
 *
 * @param inline comments on a line that exists on the RIGHT side of the PR's diff hunks
 * @param moved  comments whose file or line is outside the diff, or beyond the inline-comment cap
 */
public record PlannedReview(List<ReviewComment> inline, List<ReviewComment> moved) {

    /** The fallback when GitHub rejects the inline comments: everything goes into the body. */
    public PlannedReview allInBody() {
        return new PlannedReview(List.of(), java.util.stream.Stream.concat(inline.stream(), moved.stream()).toList());
    }
}
