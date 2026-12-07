package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.graph.GraphNodeKind;

/**
 * A piece of retrieved code shown to the model, numbered as in the prompt.
 *
 * @param via how it was found: {@code semantic} (vector search) or {@code caller}/{@code callee} (graph)
 */
public record ChatSource(
        int index,
        String nodeId,
        GraphNodeKind kind,
        String name,
        String filePath,
        int startLine,
        int endLine,
        Double score,
        String via) {
}
