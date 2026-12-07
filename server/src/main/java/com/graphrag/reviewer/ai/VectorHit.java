package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.graph.GraphNodeKind;

/** One semantic search result; {@code nodeId} is the entry point for graph expansion. */
public record VectorHit(
        String nodeId,
        GraphNodeKind kind,
        String filePath,
        int startLine,
        int endLine,
        double score,
        String text) {
}
