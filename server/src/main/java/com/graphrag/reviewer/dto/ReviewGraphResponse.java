package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.graph.GraphEdgeView;
import com.graphrag.reviewer.graph.GraphNodeView;
import com.graphrag.reviewer.graph.ImpactSubgraph;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The impacted subgraph of a review in the {@code {nodes, links}} shape that force-graph libraries take.
 * Links whose endpoints are missing from the snapshot are dropped, because force-graph rejects them.
 */
public record ReviewGraphResponse(List<GraphNodeView> nodes, List<GraphEdgeView> links, boolean truncated) {

    public static ReviewGraphResponse from(ImpactSubgraph graph) {
        if (graph == null) {
            return new ReviewGraphResponse(List.of(), List.of(), false);
        }
        Set<String> ids = graph.nodes().stream().map(GraphNodeView::id).collect(Collectors.toSet());
        List<GraphEdgeView> links = graph.edges().stream()
                .filter(e -> ids.contains(e.source()) && ids.contains(e.target()))
                .toList();
        return new ReviewGraphResponse(graph.nodes(), links, graph.truncated());
    }
}
