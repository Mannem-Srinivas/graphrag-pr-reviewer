package com.graphrag.reviewer.graph;

/** Inclusive, 1-based line range in a file (for example a changed diff hunk on the new side). */
public record LineRange(int start, int end) {

    public LineRange {
        if (start < 1 || end < start) {
            throw new IllegalArgumentException("Invalid line range " + start + ".." + end);
        }
    }
}
