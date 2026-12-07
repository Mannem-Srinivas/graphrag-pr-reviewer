package com.graphrag.reviewer.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.ai.Category;
import com.graphrag.reviewer.ai.ReviewComment;
import com.graphrag.reviewer.ai.Severity;
import com.graphrag.reviewer.parser.FileDiff;
import com.graphrag.reviewer.parser.UnifiedDiffParser;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ReviewCommentPlannerTest {

    private static final String SERVICE = "src/main/java/acme/OrderService.java";
    private static final String UTIL = "src/main/java/acme/util/Strings.java";
    private final ReviewCommentPlanner planner = new ReviewCommentPlanner();
    private final Map<String, FileDiff> diffs = Map.of(
            // new-side lines 10..13 are commentable (10 context, 11-12 added, 13 context)
            SERVICE, new UnifiedDiffParser().parse("@@ -10,3 +10,4 @@\n ctx\n-old\n+new1\n+new2\n ctx"),
            UTIL, new UnifiedDiffParser().parse("@@ -1,1 +1,2 @@\n a\n+b"));

    private static ReviewComment comment(String path, int line, Severity severity) {
        return new ReviewComment(path, line, severity, Category.BUG, "issue at " + line, "fix");
    }

    @Test
    void keepsCommentsOnChangedOrContextLinesInline() {
        PlannedReview plan = planner.plan(List.of(comment(SERVICE, 11, Severity.WARNING), comment(SERVICE, 13, Severity.INFO)),
                diffs, 10);

        assertThat(plan.inline()).extracting(ReviewComment::lineNumber).containsExactly(11, 13);
        assertThat(plan.moved()).isEmpty();
    }

    @Test
    void movesLinesOutsideHunksAndUnknownFilesToBody() {
        PlannedReview plan = planner.plan(List.of(
                comment(SERVICE, 9, Severity.WARNING),      // just before the hunk
                comment(SERVICE, 40, Severity.CRITICAL),    // far away
                comment("src/main/java/acme/NotInPr.java", 3, Severity.INFO)), diffs, 10);

        assertThat(plan.inline()).isEmpty();
        assertThat(plan.moved()).extracting(ReviewComment::lineNumber).containsExactly(40, 9, 3);
    }

    @Test
    void normalisesPathsModelsCopyFromDiffHeaders() {
        PlannedReview plan = planner.plan(List.of(
                comment("b/" + SERVICE, 12, Severity.INFO),
                comment("/" + UTIL, 2, Severity.INFO),
                comment("Strings.java", 1, Severity.INFO)), diffs, 10);

        assertThat(plan.inline()).extracting(ReviewComment::filePath).containsExactly(SERVICE, UTIL, UTIL);
    }

    @Test
    void capsInlineCommentsKeepingTheMostSevereAndDeduplicatesLocations() {
        PlannedReview plan = planner.plan(List.of(
                comment(SERVICE, 10, Severity.INFO),
                comment(SERVICE, 11, Severity.CRITICAL),
                comment(SERVICE, 11, Severity.WARNING),
                comment(SERVICE, 12, Severity.WARNING)), diffs, 2);

        assertThat(plan.inline()).extracting(ReviewComment::severity).containsExactly(Severity.CRITICAL, Severity.WARNING);
        assertThat(plan.inline()).extracting(ReviewComment::lineNumber).containsExactly(11, 12);
        assertThat(plan.moved()).hasSize(2);
        assertThat(plan.allInBody().moved()).hasSize(4);
        assertThat(plan.allInBody().inline()).isEmpty();
    }
}
