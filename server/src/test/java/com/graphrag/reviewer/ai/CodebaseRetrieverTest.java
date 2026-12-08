package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.graphrag.reviewer.config.ChatProperties;
import com.graphrag.reviewer.dto.ChatSource;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CodebaseRetrieverTest {

    private final CodeVectorIndex vectors = mock(CodeVectorIndex.class);
    private final GraphTraversalRepository graph = mock(GraphTraversalRepository.class);

    private CodebaseRetriever retriever(int maxContextTokens) {
        return new CodebaseRetriever(vectors, graph,
                new ChatProperties(3, 50, maxContextTokens, 10, 4000, 0, Duration.ofMillis(1)));
    }

    private static GraphNodeView node(String id, String detail, String file, int line, ImpactRole role) {
        return new GraphNodeView(id, GraphNodeKind.METHOD, detail, detail, file, line, line + 4, role);
    }

    @Test
    void combinesSemanticHitsWithCallersAndCallees() {
        when(vectors.search("r", "how are orders placed?", 3)).thenReturn(List.of(
                new VectorHit("r:place", GraphNodeKind.METHOD, "OrderService.java", 20, 30, 0.91,
                        "// acme.OrderService.place(String)\n// OrderService.java\nOrder place(String id) { return repo.save(id); }"),
                new VectorHit("r:Order", GraphNodeKind.CLASS, "Order.java", 1, 9, 0.7, "// acme.Order\nrecord Order(String id) {}")));
        when(graph.expand("r", List.of("r:place"), 1, 50)).thenReturn(new ImpactSubgraph(
                List.of(node("r:place", "acme.OrderService.place(String)", "OrderService.java", 20, ImpactRole.SEED),
                        node("r:handle", "acme.Controller.handle()", "Controller.java", 5, ImpactRole.CALLER),
                        node("r:save", "acme.Repo.save(String)", "Repo.java", 3, ImpactRole.CALLEE)),
                List.of(new GraphEdgeView("r:handle", "r:place", "CALLS", true),
                        new GraphEdgeView("r:place", "r:save", "CALLS", false)),
                false));
        when(vectors.textsFor(Set.of("r:handle", "r:save")))
                .thenReturn(Map.of("r:handle", "void handle() { service.place(\"1\"); }", "r:save", "void save(String id) {}"));

        ChatContext context = retriever(6000).retrieve("r", "how are orders placed?");

        assertThat(context.text())
                .contains("Source OrderService.java:20-30 — acme.OrderService.place(String) (semantic match 0.91)")
                .contains("called by: acme.Controller.handle() (Controller.java:5)")
                .contains("calls: acme.Repo.save(String) (Repo.java:3) [unresolved]")
                .contains("Source Order.java:1-9 — acme.Order")
                .contains("Source Controller.java:5-9 — acme.Controller.handle() (caller of a match)")
                .contains("service.place(\"1\")")
                .doesNotContainPattern("\\[\\d+]");   // numbered headers make the model cite "[2]"
        assertThat(context.sources()).extracting(ChatSource::via).containsExactly("semantic", "semantic", "caller", "callee");
        assertThat(context.sources()).extracting(ChatSource::index).containsExactly(1, 2, 3, 4);
    }

    @Test
    void respectsTheBudgetButAlwaysKeepsTheBestMatch() {
        when(vectors.search(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of(
                new VectorHit("r:a", GraphNodeKind.CLASS, "A.java", 1, 400, 0.9, "x".repeat(3000)),
                new VectorHit("r:b", GraphNodeKind.CLASS, "B.java", 1, 400, 0.8, "y".repeat(3000))));

        ChatContext context = retriever(500).retrieve("r", "q");

        assertThat(context.sources()).extracting(ChatSource::filePath).containsExactly("A.java");
        verify(graph, never()).expand(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void emptyWhenNothingMatches() {
        when(vectors.search(any(), any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(List.of());

        assertThat(retriever(6000).retrieve("r", "q").isEmpty()).isTrue();
    }
}
