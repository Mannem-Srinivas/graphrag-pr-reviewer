package com.graphrag.reviewer.parser;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.graph.LineRange;
import org.junit.jupiter.api.Test;

class UnifiedDiffParserTest {

    private final UnifiedDiffParser parser = new UnifiedDiffParser();

    @Test
    void modificationMapsOldLinesAndCommentableNewLines() {
        String patch = """
                @@ -10,5 +10,6 @@ public class OrderService {
                     public Order place(String id, int qty) {
                -        Order o = new Order(id, qty);
                +        Order o = new Order(id, Math.max(qty, 1));
                +        log.info("placing {}", id);
                         validate(o);
                         return o;
                     }""";

        FileDiff diff = parser.parse(patch);

        assertThat(diff.addedLines()).containsExactly(11, 12);
        assertThat(diff.commentableLines()).containsExactly(10, 11, 12, 13, 14, 15);
        assertThat(diff.isCommentable(16)).isFalse();
        assertThat(diff.oldChangedRanges()).containsExactly(new LineRange(11, 12));
        assertThat(diff.addedCode()).contains("Math.max(qty, 1)", "placing {}");
        assertThat(diff.removedCode()).contains("new Order(id, qty)");
    }

    @Test
    void multipleHunksAndDeletionsProduceSeparateRanges() {
        String patch = """
                @@ -3,3 +3,2 @@
                 a
                -b
                 c
                @@ -40,2 +39,3 @@
                 x
                +y
                 z
                \\ No newline at end of file
                """;

        FileDiff diff = parser.parse(patch);

        assertThat(diff.oldChangedRanges()).containsExactly(new LineRange(4, 4), new LineRange(40, 41));
        assertThat(diff.commentableLines()).containsExactly(3, 4, 39, 40, 41);
    }

    @Test
    void newFileHasNoOldSideAndEmptyPatchIsEmpty() {
        FileDiff added = parser.parse("@@ -0,0 +1,2 @@\n+class A {\n+}");
        assertThat(added.oldChangedRanges()).isEmpty();
        assertThat(added.commentableLines()).containsExactly(1, 2);

        FileDiff none = parser.parse(null);
        assertThat(none.commentableLines()).isEmpty();
        assertThat(none.oldChangedRanges()).isEmpty();
    }

    @Test
    void annotatesNewSideLineNumbers() {
        String annotated = parser.annotate("@@ -1,2 +1,2 @@\n keep\n-old\n+new");

        assertThat(annotated).contains("@@ -1,2 +1,2 @@", "     1 | keep", "-      | old", "+    2 | new");
    }
}
