package com.graphrag.reviewer.parser;

import com.graphrag.reviewer.graph.LineRange;
import java.util.List;
import java.util.SortedSet;

/**
 * What one file's unified diff changes, seen from both sides.
 *
 * @param commentableLines   new-side (RIGHT) line numbers present in the diff — added or context lines.
 *                           GitHub only accepts inline review comments on these lines (422 otherwise).
 * @param addedLines         new-side line numbers of added lines
 * @param oldChangedRanges   old-side line ranges touched by the change (deleted lines, plus the lines around
 *                           each insertion point). These are mapped to methods of the indexed base snapshot.
 * @param addedCode          text of the added lines, used as the semantic search query
 * @param removedCode        text of the removed lines
 */
public record FileDiff(
        SortedSet<Integer> commentableLines,
        SortedSet<Integer> addedLines,
        List<LineRange> oldChangedRanges,
        String addedCode,
        String removedCode) {

    public boolean isCommentable(int newLine) {
        return commentableLines.contains(newLine);
    }
}
