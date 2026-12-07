package com.graphrag.reviewer.graph;

import java.util.List;

/**
 * The bounded neighbourhood of a set of changed methods. Stored with each review as a JSON snapshot,
 * so the visualizer shows the graph as it was when the review ran, even after later re-indexing.
 *
 * @param truncated {@code true} when a traversal hit its row limit and some neighbours were left out
 */
public record ImpactSubgraph(List<GraphNodeView> nodes, List<GraphEdgeView> edges, boolean truncated) {

    public static ImpactSubgraph empty() {
        return new ImpactSubgraph(List.of(), List.of(), false);
    }
}
