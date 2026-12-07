package com.graphrag.reviewer.graph;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Repository;

/**
 * Bounded Cypher traversals over the code graph — the "graph" half of GraphRAG.
 *
 * <p>Retrieval starts from seed methods (methods a PR changes, or vector-search hits for chat) and
 * expands to the code most likely to be affected: upstream callers, downstream callees, the declaring
 * type and its subtypes, and files importing the seed's file. Each expansion is a separate query with
 * its own row limit rather than one large query, because a single unbounded pattern over a
 * well-connected method (a logger, a utility) can enumerate a combinatorial number of paths. Separate
 * queries keep every hop category represented even when one of them is huge, and the
 * {@link ImpactSubgraph#truncated()} flag tells the prompt builder that context was cut.
 *
 * <p>Hop counts cannot be Cypher parameters inside a variable-length pattern, so they are validated
 * as integers in [1, 2] and formatted into the query text; no user-supplied string is ever
 * concatenated into Cypher.
 */
@Repository
public class GraphTraversalRepository {

    static final int MAX_HOPS = 2;

    private final Neo4jClient neo4jClient;

    public GraphTraversalRepository(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    /** Methods in {@code filePath} whose line span overlaps any of {@code ranges} — the PR's changed methods. */
    public List<GraphNodeView> findMethodsOverlapping(String repoId, String filePath, Collection<LineRange> ranges) {
        if (ranges.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> rangeParams = ranges.stream()
                .map(r -> Map.<String, Object>of("start", r.start(), "end", r.end()))
                .toList();
        String cypher = """
                MATCH (n:Method {repoId: $repoId, filePath: $filePath})
                WHERE any(r IN $ranges WHERE n.startLine <= r.end AND n.endLine >= r.start)
                RETURN %s AS node
                ORDER BY n.startLine""".formatted(projection("n"));
        return neo4jClient.query(cypher)
                .bindAll(Map.of("repoId", repoId, "filePath", filePath, "ranges", rangeParams))
                .fetch().all().stream()
                .map(row -> toNode(row.get("node"), ImpactRole.SEED))
                .toList();
    }

    /**
     * Expands from {@code seedMethodIds} up to {@code hops} relationships in each direction.
     *
     * @param hops 1 or 2
     * @param maxRowsPerQuery row cap applied to each expansion category independently
     */
    public ImpactSubgraph expand(String repoId, Collection<String> seedMethodIds, int hops, int maxRowsPerQuery) {
        if (hops < 1 || hops > MAX_HOPS) {
            throw new IllegalArgumentException("hops must be between 1 and " + MAX_HOPS + " but was " + hops);
        }
        if (maxRowsPerQuery < 1) {
            throw new IllegalArgumentException("maxRowsPerQuery must be positive");
        }
        if (seedMethodIds.isEmpty()) {
            return ImpactSubgraph.empty();
        }
        Set<String> seeds = new LinkedHashSet<>(seedMethodIds);
        Map<String, Object> params = Map.of("repoId", repoId, "ids", List.copyOf(seeds), "limit", maxRowsPerQuery);
        SubgraphBuilder builder = new SubgraphBuilder(seeds);

        String seedQuery = """
                MATCH (n:Method {repoId: $repoId}) WHERE n.id IN $ids
                RETURN %s AS node""".formatted(projection("n"));
        neo4jClient.query(seedQuery).bindAll(params).fetch().all()
                .forEach(row -> builder.addNode(toNode(row.get("node"), ImpactRole.SEED)));

        builder.addEdges(runEdgeQuery("""
                MATCH p = (other:Method {repoId: $repoId})-[:CALLS*1..%d]->(seed:Method)
                WHERE seed.id IN $ids
                UNWIND relationships(p) AS r
                WITH DISTINCT r LIMIT $limit
                """.formatted(hops), params), ImpactRole.CALLER, maxRowsPerQuery);

        builder.addEdges(runEdgeQuery("""
                MATCH p = (seed:Method)-[:CALLS*1..%d]->(other:Method {repoId: $repoId})
                WHERE seed.id IN $ids
                UNWIND relationships(p) AS r
                WITH DISTINCT r LIMIT $limit
                """.formatted(hops), params), ImpactRole.CALLEE, maxRowsPerQuery);

        builder.addEdges(runEdgeQuery("""
                MATCH (:Class {repoId: $repoId})-[r:HAS_METHOD]->(seed:Method)
                WHERE seed.id IN $ids
                WITH DISTINCT r LIMIT $limit
                """, params), ImpactRole.DECLARING_TYPE, maxRowsPerQuery);

        builder.addEdges(runEdgeQuery("""
                MATCH (c:Class {repoId: $repoId})-[:HAS_METHOD]->(seed:Method)
                WHERE seed.id IN $ids
                MATCH p = (:Class {repoId: $repoId})-[:EXTENDS|IMPLEMENTS*1..%d]->(c)
                UNWIND relationships(p) AS r
                WITH DISTINCT r LIMIT $limit
                """.formatted(hops), params), ImpactRole.SUBTYPE, maxRowsPerQuery);

        builder.addEdges(runEdgeQuery("""
                MATCH (:File {repoId: $repoId})-[r:DECLARES]->(:Class)-[:HAS_METHOD]->(seed:Method)
                WHERE seed.id IN $ids
                WITH DISTINCT r LIMIT $limit
                """, params), ImpactRole.SEED_FILE, maxRowsPerQuery);

        builder.addEdges(runEdgeQuery("""
                MATCH (f:File {repoId: $repoId})-[:DECLARES]->(:Class)-[:HAS_METHOD]->(seed:Method)
                WHERE seed.id IN $ids
                WITH DISTINCT f
                MATCH (:File {repoId: $repoId})-[r:IMPORTS]->(f)
                WITH DISTINCT r LIMIT $limit
                """, params), ImpactRole.IMPORTER, maxRowsPerQuery);

        return builder.build();
    }

    /** Content hash per method id, so re-indexing can skip re-embedding unchanged methods. */
    public Map<String, String> methodContentHashes(String repoId) {
        Map<String, String> hashes = new HashMap<>();
        neo4jClient.query("MATCH (m:Method {repoId: $repoId}) RETURN m.id AS id, m.contentHash AS hash")
                .bind(repoId).to("repoId")
                .fetch().all()
                .forEach(row -> hashes.put((String) row.get("id"), (String) row.get("hash")));
        return hashes;
    }

    public GraphStats stats(String repoId) {
        return neo4jClient.query("""
                        RETURN COUNT { MATCH (:File {repoId: $repoId}) } AS files,
                               COUNT { MATCH (:Class {repoId: $repoId}) } AS classes,
                               COUNT { MATCH (:Method {repoId: $repoId}) } AS methods,
                               COUNT { MATCH (:Method {repoId: $repoId})-[:CALLS]->() } AS callEdges,
                               COUNT { MATCH (:Method {repoId: $repoId})-[:CALLS {resolved: true}]->() } AS resolved""")
                .bind(repoId).to("repoId")
                .fetchAs(GraphStats.class)
                .mappedBy((typeSystem, record) -> new GraphStats(
                        record.get("files").asLong(),
                        record.get("classes").asLong(),
                        record.get("methods").asLong(),
                        record.get("callEdges").asLong(),
                        record.get("resolved").asLong()))
                .one()
                .orElseThrow();
    }

    private List<Map<String, Object>> runEdgeQuery(String matchAndLimit, Map<String, Object> params) {
        String cypher = matchAndLimit + """
                WITH r, startNode(r) AS a, endNode(r) AS b
                RETURN %s AS source, %s AS target, type(r) AS type, r.resolved AS resolved
                """.formatted(projection("a"), projection("b"));
        return new ArrayList<>(neo4jClient.query(cypher).bindAll(params).fetch().all());
    }

    /** Map projection that works for Method, Class and File nodes alike. */
    private static String projection(String var) {
        return ("{id: %1$s.id, labels: labels(%1$s), name: coalesce(%1$s.name, %1$s.path), "
                + "detail: coalesce(%1$s.fqSignature, %1$s.fullName, %1$s.path), "
                + "filePath: coalesce(%1$s.filePath, %1$s.path), "
                + "startLine: %1$s.startLine, endLine: %1$s.endLine}").formatted(var);
    }

    @SuppressWarnings("unchecked")
    static GraphNodeView toNode(Object value, ImpactRole role) {
        Map<String, Object> map = (Map<String, Object>) value;
        List<String> labels = (List<String>) map.get("labels");
        GraphNodeKind kind = labels.contains("Method") ? GraphNodeKind.METHOD
                : labels.contains("Class") ? GraphNodeKind.CLASS
                : GraphNodeKind.FILE;
        return new GraphNodeView(
                (String) map.get("id"),
                kind,
                (String) map.get("name"),
                (String) map.get("detail"),
                (String) map.get("filePath"),
                toInteger(map.get("startLine")),
                toInteger(map.get("endLine")),
                role);
    }

    private static Integer toInteger(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    /** Merges nodes reached by several queries, keeping the highest-priority role per node. */
    static final class SubgraphBuilder {

        private final Set<String> seeds;
        private final Map<String, GraphNodeView> nodes = new LinkedHashMap<>();
        private final Set<GraphEdgeView> edges = new LinkedHashSet<>();
        private boolean truncated;

        SubgraphBuilder(Set<String> seeds) {
            this.seeds = seeds;
        }

        void addNode(GraphNodeView node) {
            ImpactRole role = seeds.contains(node.id()) ? ImpactRole.SEED : node.role();
            nodes.merge(node.id(), node.withRole(role),
                    (existing, incoming) -> incoming.role().ordinal() < existing.role().ordinal() ? incoming : existing);
        }

        void addEdges(List<Map<String, Object>> rows, ImpactRole role, int limit) {
            if (rows.size() >= limit) {
                truncated = true;
            }
            for (Map<String, Object> row : rows) {
                GraphNodeView source = toNode(row.get("source"), role);
                GraphNodeView target = toNode(row.get("target"), role);
                addNode(source);
                addNode(target);
                edges.add(new GraphEdgeView(source.id(), target.id(), (String) row.get("type"),
                        row.get("resolved") instanceof Boolean b ? b : null));
            }
        }

        ImpactSubgraph build() {
            return new ImpactSubgraph(List.copyOf(nodes.values()), List.copyOf(edges), truncated);
        }
    }
}
