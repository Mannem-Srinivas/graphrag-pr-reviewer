package com.graphrag.reviewer.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.graphrag.reviewer.IntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;

@IntegrationTest
class GraphTraversalRepositoryIT {

    private static final String REPO = "github:acme/traversal";

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private GraphTraversalRepository traversals;

    @Autowired
    private MethodNodeRepository methodNodes;

    @BeforeEach
    void seedGraph() {
        GraphFixture.create(neo4jClient, REPO);
    }

    @Test
    void schemaConstraintsAndIndexesExist() {
        List<String> names = neo4jClient.query("SHOW CONSTRAINTS YIELD name RETURN name")
                .fetchAs(String.class).all().stream().toList();
        assertThat(names).contains("repository_id_unique", "file_id_unique", "class_id_unique",
                "method_id_unique", "code_embedding_id_unique");

        List<String> indexes = neo4jClient.query("SHOW INDEXES YIELD name RETURN name")
                .fetchAs(String.class).all().stream().toList();
        assertThat(indexes).contains("method_repo_file", "method_repo_name", "code_embedding_index");
    }

    @Test
    void mapsChangedLinesToOverlappingMethods() {
        List<GraphNodeView> changed = traversals.findMethodsOverlapping(REPO, "src/main/java/acme/OrderService.java",
                List.of(new LineRange(24, 28)));

        assertThat(changed).extracting(GraphNodeView::name).containsExactly("place", "cancel");
        assertThat(changed).allSatisfy(n -> assertThat(n.role()).isEqualTo(ImpactRole.SEED));

        assertThat(traversals.findMethodsOverlapping(REPO, "src/main/java/acme/OrderService.java",
                List.of(new LineRange(36, 40)))).isEmpty();
        assertThat(methodNodes.findOverlapping(REPO, "src/main/java/acme/OrderService.java", 1, 12))
                .extracting(MethodNode::name).containsExactly("place");
    }

    @Test
    void expandsCallersCalleesTypesAndImporters() {
        String place = GraphFixture.methodId(REPO, "acme.OrderService.place(java.lang.String,int)");

        ImpactSubgraph graph = traversals.expand(REPO, List.of(place), 2, 100);

        Map<String, ImpactRole> roles = graph.nodes().stream()
                .collect(Collectors.toMap(GraphNodeView::name, GraphNodeView::role, (a, b) -> a));
        assertThat(roles).containsEntry("place", ImpactRole.SEED)
                .containsEntry("handle", ImpactRole.CALLER)
                .containsEntry("call", ImpactRole.CALLER)          // 2 hops upstream
                .containsEntry("save", ImpactRole.CALLEE)
                .containsEntry("log", ImpactRole.CALLEE)
                .containsEntry("OrderService", ImpactRole.DECLARING_TYPE)
                .containsEntry("FastOrderService", ImpactRole.SUBTYPE)
                .containsEntry("src/main/java/acme/OrderService.java", ImpactRole.SEED_FILE)
                .containsEntry("src/main/java/acme/Controller.java", ImpactRole.IMPORTER);
        assertThat(roles).doesNotContainKey("cancel");

        Map<String, GraphNodeView> byId = graph.nodes().stream()
                .collect(Collectors.toMap(GraphNodeView::id, Function.identity()));
        assertThat(graph.edges())
                .filteredOn(e -> e.type().equals("CALLS") && byId.get(e.target()).name().equals("log"))
                .singleElement()
                .satisfies(e -> assertThat(e.resolved()).isFalse());
        assertThat(graph.edges()).extracting(GraphEdgeView::type)
                .contains("CALLS", "HAS_METHOD", "EXTENDS", "DECLARES", "IMPORTS");
        assertThat(graph.truncated()).isFalse();
    }

    @Test
    void oneHopStopsAtDirectNeighboursAndLimitsAreReported() {
        String place = GraphFixture.methodId(REPO, "acme.OrderService.place(java.lang.String,int)");

        ImpactSubgraph oneHop = traversals.expand(REPO, List.of(place), 1, 100);
        assertThat(oneHop.nodes()).extracting(GraphNodeView::name).contains("handle").doesNotContain("call");

        ImpactSubgraph limited = traversals.expand(REPO, List.of(place), 2, 1);
        assertThat(limited.truncated()).isTrue();

        // @Repository exception translation wraps the IllegalArgumentException for callers.
        assertThatThrownBy(() -> traversals.expand(REPO, List.of(place), 3, 10))
                .isInstanceOf(InvalidDataAccessApiUsageException.class)
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void stats() {
        GraphStats stats = traversals.stats(REPO);

        assertThat(stats).isEqualTo(new GraphStats(7, 7, 6, 4, 3));
        assertThat(stats.resolvedPercent()).isEqualTo(75.0);
    }
}
