package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.parser.FileDiff;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Validates every model comment against the actual diff before anything is posted.
 *
 * <p>GitHub rejects the <em>whole</em> review with HTTP 422 if a single inline comment points at a line
 * that is not part of a diff hunk, and LLMs regularly cite a line of the old file, a line just outside a
 * hunk or a file that was not changed. Rather than lose the review, such comments are moved into the
 * review body, where any location is allowed. Paths are matched exactly, with a lenient second pass for
 * the {@code a/}, {@code b/} or leading-slash prefixes models copy from diff headers.
 *
 * <p>When there are more valid comments than the inline cap, the most severe are kept inline.
 */
@Component
public class ReviewCommentPlanner {

    public PlannedReview plan(List<ReviewComment> comments, Map<String, FileDiff> diffs, int maxInline) {
        List<ReviewComment> sorted = comments.stream()
                .sorted(Comparator.comparing(ReviewComment::severity))
                .toList();
        List<ReviewComment> inline = new ArrayList<>();
        List<ReviewComment> moved = new ArrayList<>();
        Set<String> usedLocations = new HashSet<>();
        for (ReviewComment comment : sorted) {
            String path = resolvePath(comment.filePath(), diffs);
            FileDiff diff = path == null ? null : diffs.get(path);
            boolean onDiff = diff != null && diff.isCommentable(comment.lineNumber());
            if (onDiff && inline.size() < maxInline && usedLocations.add(path + ":" + comment.lineNumber())) {
                inline.add(withPath(comment, path));
            } else {
                moved.add(path == null ? comment : withPath(comment, path));
            }
        }
        return new PlannedReview(List.copyOf(inline), List.copyOf(moved));
    }

    static String resolvePath(String rawPath, Map<String, FileDiff> diffs) {
        if (rawPath == null) {
            return null;
        }
        String path = rawPath.trim();
        if (diffs.containsKey(path)) {
            return path;
        }
        String stripped = path.replaceFirst("^(a/|b/|/|\\./)", "");
        if (diffs.containsKey(stripped)) {
            return stripped;
        }
        // A bare file name is accepted only when it identifies exactly one changed file.
        List<String> bySuffix = diffs.keySet().stream().filter(p -> p.endsWith("/" + stripped)).toList();
        return bySuffix.size() == 1 ? bySuffix.get(0) : null;
    }

    private static ReviewComment withPath(ReviewComment c, String path) {
        return path.equals(c.filePath()) ? c
                : new ReviewComment(path, c.lineNumber(), c.severity(), c.category(), c.issueDescription(), c.suggestedFix());
    }
}
