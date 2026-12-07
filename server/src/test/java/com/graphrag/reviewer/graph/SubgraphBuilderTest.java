package com.graphrag.reviewer.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SubgraphBuilderTest {

    private static Map<String, Object> node(String id, String label, String name) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", id);
        map.put("labels", List.of(label));
        map.put("name", name);
        map.put("detail", name);
        map.put("filePath", "F.java");
        map.put("startLine", 1L);
        map.put("endLine", 9L);
        return map;
    }

    private static Map<String, Object> edge(Map<String, Object> source, Map<String, Object> target, String type, Boolean resolved) {
        Map<String, Object> row = new HashMap<>();
        row.put("source", source);
        row.put("target", target);
        row.put("type", type);
        row.put("resolved", resolved);
        return row;
    }

    @Test
    void seedsKeepSeedRoleAndHigherPriorityRoleWins() {
        var seed = node("s", "Method", "seed");
        var both = node("b", "Method", "both");
        var builder = new GraphTraversalRepository.SubgraphBuilder(Set.of("s"));

        builder.addEdges(List.of(edge(seed, both, "CALLS", true)), ImpactRole.CALLEE, 10);
        builder.addEdges(List.of(edge(both, seed, "CALLS", false)), ImpactRole.CALLER, 10);
        ImpactSubgraph graph = builder.build();

        assertThat(graph.nodes()).extracting(GraphNodeView::id, GraphNodeView::role)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("s", ImpactRole.SEED),
                        org.assertj.core.groups.Tuple.tuple("b", ImpactRole.CALLER));
        assertThat(graph.edges()).containsExactly(
                new GraphEdgeView("s", "b", "CALLS", true),
                new GraphEdgeView("b", "s", "CALLS", false));
        assertThat(graph.truncated()).isFalse();
    }

    @Test
    void duplicateEdgesAreMergedAndLimitMarksTruncation() {
        var a = node("a", "Class", "A");
        var b = node("b", "Class", "B");
        var builder = new GraphTraversalRepository.SubgraphBuilder(Set.of());

        builder.addEdges(List.of(edge(a, b, "EXTENDS", null), edge(a, b, "EXTENDS", null)), ImpactRole.SUBTYPE, 2);

        ImpactSubgraph graph = builder.build();
        assertThat(graph.edges()).hasSize(1);
        assertThat(graph.truncated()).isTrue();
    }

    @Test
    void mapsNodeKindsAndNumbers() {
        GraphNodeView file = GraphTraversalRepository.toNode(node("f", "File", "src/A.java"), ImpactRole.IMPORTER);
        GraphNodeView method = GraphTraversalRepository.toNode(node("m", "Method", "run"), ImpactRole.CALLEE);

        assertThat(file.kind()).isEqualTo(GraphNodeKind.FILE);
        assertThat(method.kind()).isEqualTo(GraphNodeKind.METHOD);
        assertThat(method.startLine()).isEqualTo(1);
        assertThat(method.endLine()).isEqualTo(9);
    }

    @Test
    void valueObjectsValidate() {
        assertThatThrownBy(() -> new LineRange(0, 3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LineRange(5, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new GraphStats(1, 1, 1, 0, 0).resolvedPercent()).isZero();
        assertThat(new GraphStats(1, 1, 1, 3, 2).resolvedPercent()).isEqualTo(66.7);
        assertThat(RepositoryNode.idFor("Acme", "Shop")).isEqualTo("github:acme/shop");
        assertThat(MethodNode.idFor("github:acme/shop", "a.B.c()")).isEqualTo("github:acme/shop:a.B.c()");
    }
}
