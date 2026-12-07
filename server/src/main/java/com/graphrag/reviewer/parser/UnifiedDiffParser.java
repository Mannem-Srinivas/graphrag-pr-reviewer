package com.graphrag.reviewer.parser;

import com.graphrag.reviewer.graph.LineRange;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Parses the {@code patch} field GitHub returns for each pull request file (a unified diff without the
 * {@code ---/+++} header).
 *
 * <p><b>Why both sides.</b> The code graph describes the indexed base branch, so mapping a change to
 * methods must use <em>old-side</em> line numbers: a deleted line's old number, and for a pure insertion
 * the old lines on either side of the insertion point. Inline review comments, on the other hand, must
 * reference <em>new-side</em> (RIGHT) lines that appear in a hunk, so those are collected separately.
 */
@Component
public class UnifiedDiffParser {

    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*");

    public FileDiff parse(String patch) {
        SortedSet<Integer> commentable = new TreeSet<>();
        SortedSet<Integer> added = new TreeSet<>();
        SortedSet<Integer> oldTouched = new TreeSet<>();
        StringBuilder addedCode = new StringBuilder();
        StringBuilder removedCode = new StringBuilder();
        if (patch == null || patch.isBlank()) {
            return new FileDiff(commentable, added, List.of(), "", "");
        }

        int oldLine = 0;
        int newLine = 0;
        boolean inHunk = false;
        String[] lines = patch.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher header = HUNK_HEADER.matcher(line);
            if (header.matches()) {
                oldLine = Integer.parseInt(header.group(1));
                newLine = Integer.parseInt(header.group(3));
                inHunk = true;
                continue;
            }
            boolean trailingEmpty = line.isEmpty() && i == lines.length - 1;
            if (!inHunk || trailingEmpty) {
                continue;
            }
            char marker = line.isEmpty() ? ' ' : line.charAt(0);
            switch (marker) {
                case '+' -> {
                    commentable.add(newLine);
                    added.add(newLine);
                    addedCode.append(line, 1, line.length()).append('\n');
                    if (oldLine - 1 >= 1) {
                        oldTouched.add(oldLine - 1);
                    }
                    if (oldLine >= 1) {
                        oldTouched.add(oldLine);
                    }
                    newLine++;
                }
                case '-' -> {
                    oldTouched.add(oldLine);
                    removedCode.append(line, 1, line.length()).append('\n');
                    oldLine++;
                }
                case '\\' -> {
                    // "\ No newline at end of file" — not a line of either side
                }
                default -> {
                    commentable.add(newLine);
                    oldLine++;
                    newLine++;
                }
            }
        }
        return new FileDiff(Collections.unmodifiableSortedSet(commentable), Collections.unmodifiableSortedSet(added),
                toRanges(oldTouched), addedCode.toString(), removedCode.toString());
    }

    /**
     * Renders a patch with explicit new-side line numbers ({@code "+  42 | code"}, {@code "   43 | code"},
     * {@code "-     | code"}), so the model can cite exact lines instead of counting hunk offsets itself.
     */
    public String annotate(String patch) {
        if (patch == null || patch.isBlank()) {
            return "(no textual diff: binary file or diff too large)";
        }
        StringBuilder out = new StringBuilder();
        int newLine = 0;
        String[] lines = patch.split("\r?\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            Matcher header = HUNK_HEADER.matcher(line);
            if (header.matches()) {
                newLine = Integer.parseInt(header.group(3));
                out.append(line).append('\n');
                continue;
            }
            if (line.isEmpty() && i == lines.length - 1) {
                continue;
            }
            char marker = line.isEmpty() ? ' ' : line.charAt(0);
            String code = line.isEmpty() ? "" : line.substring(1);
            switch (marker) {
                case '+' -> out.append(String.format("+%5d | %s%n", newLine++, code));
                case '-' -> out.append(String.format("-      | %s%n", code));
                case '\\' -> { }
                default -> out.append(String.format(" %5d | %s%n", newLine++, code));
            }
        }
        return out.toString();
    }

    static List<LineRange> toRanges(SortedSet<Integer> lines) {
        List<LineRange> ranges = new ArrayList<>();
        Integer start = null;
        Integer previous = null;
        for (int line : lines) {
            if (start == null) {
                start = line;
            } else if (line != previous + 1) {
                ranges.add(new LineRange(start, previous));
                start = line;
            }
            previous = line;
        }
        if (start != null) {
            ranges.add(new LineRange(start, previous));
        }
        return List.copyOf(ranges);
    }
}
