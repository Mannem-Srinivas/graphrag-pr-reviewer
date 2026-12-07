package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.graphrag.reviewer.config.RetrievalProperties;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.GraphStats;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.graph.ImpactRole;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import com.graphrag.reviewer.graph.LineRange;
import com.graphrag.reviewer.parser.UnifiedDiffParser;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HybridRetrieverTest {

    private final GraphTraversalRepository graph = mock(GraphTraversalRepository.class);
    private final CodeVectorIndex vectors = mock(CodeVectorIndex.class);
    private final HybridRetriever retriever = new HybridRetriever(new UnifiedDiffParser(), graph, vectors,
            new RetrievalProperties(2, 2, 100, 0.0));

    private static GraphNodeView node(String id, ImpactRole role) {
        return new GraphNodeView(id, GraphNodeKind.METHOD, id, id, "F.java", 1, 5, role);
    }

    @Test
    void mapsRenamedFilesByOldPathExpandsGraphAndExcludesSeedsFromSemanticHits() {
        when(graph.stats("r")).thenReturn(new GraphStats(1, 1, 3, 1, 1));
        when(graph.findMethodsOverlapping(eq("r"), eq("old/A.java"), eq(List.of(new LineRange(10, 11)))))
                .thenReturn(List.of(node("seed", ImpactRole.SEED)));
        ImpactSubgraph impact = new ImpactSubgraph(
                List.of(node("seed", ImpactRole.SEED), node("caller", ImpactRole.CALLER), node("far", ImpactRole.CALLER)),
                List.of(new GraphEdgeView("caller", "seed", "CALLS", true), new GraphEdgeView("far", "caller", "CALLS", true)),
                false);
        when(graph.expand("r", Set.of("seed"), 2, 100)).thenReturn(impact);
        when(vectors.textsFor(Set.of("seed", "caller"))).thenReturn(Map.of("seed", "code"));
        when(vectors.search(eq("r"), anyString(), eq(3))).thenReturn(List.of(
                new VectorHit("seed", GraphNodeKind.METHOD, "A.java", 9, 12, 0.99, "x"),
                new VectorHit("other", GraphNodeKind.METHOD, "B.java", 1, 3, 0.7, "y"),
                new VectorHit("third", GraphNodeKind.METHOD, "C.java", 1, 3, 0.6, "z")));

        PullRequestFile renamed = new PullRequestFile("new/A.java", "renamed", 1, 1,
                "@@ -10,2 +10,2 @@\n-int a = 1;\n+int a = 2;\n same", "old/A.java");
        PullRequestFile docs = new PullRequestFile("README.md", "modified", 1, 0, "@@ -1 +1,2 @@\n x\n+y", null);
        ReviewContext context = retriever.retrieve("r", List.of(renamed, docs));

        assertThat(context.repositoryIndexed()).isTrue();
        assertThat(context.diffs()).containsKeys("new/A.java", "README.md");
        assertThat(context.changedMethods()).extracting(GraphNodeView::id).containsExactly("seed");
        assertThat(context.snippets()).containsKey("seed");
        assertThat(context.semanticHits()).extracting(VectorHit::nodeId).containsExactly("other", "third");
    }

    @Test
    void unindexedRepositoryStillReturnsDiffs() {
        when(graph.stats("r")).thenReturn(new GraphStats(0, 0, 0, 0, 0));

        ReviewContext context = retriever.retrieve("r", List.of(
                new PullRequestFile("A.java", "added", 1, 0, "@@ -0,0 +1 @@\n+class A {}", null)));

        assertThat(context.repositoryIndexed()).isFalse();
        assertThat(context.diffs()).containsKey("A.java");
        verify(graph, never()).expand(anyString(), anyCollection(), anyInt(), anyInt());
    }
}
