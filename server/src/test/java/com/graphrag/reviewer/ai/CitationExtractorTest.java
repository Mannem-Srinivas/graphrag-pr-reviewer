package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.dto.ChatCitation;
import com.graphrag.reviewer.dto.ChatSource;
import com.graphrag.reviewer.graph.GraphNodeKind;
import java.util.List;
import org.junit.jupiter.api.Test;

class CitationExtractorTest {

    private final List<ChatSource> sources = List.of(new ChatSource(1, "n1", GraphNodeKind.METHOD, "OrderService.place",
            "src/main/java/acme/OrderService.java", 20, 35, 0.8, "semantic"));

    @Test
    void verifiesCitationsAgainstRetrievedRanges() {
        String answer = """
                Orders are validated in `src/main/java/acme/OrderService.java:22` and saved at
                src/main/java/acme/OrderService.java:30-34. Shortened: OrderService.java:21.
                The scheduler lives in src/main/java/acme/Scheduler.java:5 and OrderService.java:90.
                Repeated: src/main/java/acme/OrderService.java:22.""";

        assertThat(CitationExtractor.extract(answer, sources)).containsExactly(
                new ChatCitation("src/main/java/acme/OrderService.java", 22, 22, true),
                new ChatCitation("src/main/java/acme/OrderService.java", 30, 34, true),
                new ChatCitation("OrderService.java", 21, 21, true),
                new ChatCitation("src/main/java/acme/Scheduler.java", 5, 5, false),
                new ChatCitation("OrderService.java", 90, 90, false));
    }

    @Test
    void noCitations() {
        assertThat(CitationExtractor.extract("not found in the indexed code", sources)).isEmpty();
        assertThat(CitationExtractor.extract(null, sources)).isEmpty();
    }
}
