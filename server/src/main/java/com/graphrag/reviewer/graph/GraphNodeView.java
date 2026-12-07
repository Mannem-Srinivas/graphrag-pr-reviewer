package com.graphrag.reviewer.graph;

/**
 * Compact, read-only view of a graph node for prompts, citations and the dependency visualizer.
 *
 * @param detail fully-qualified signature (method), full name (class) or path (file)
 */
public record GraphNodeView(
        String id,
        GraphNodeKind kind,
        String name,
        String detail,
        String filePath,
        Integer startLine,
        Integer endLine,
        ImpactRole role) {

    GraphNodeView withRole(ImpactRole newRole) {
        return new GraphNodeView(id, kind, name, detail, filePath, startLine, endLine, newRole);
    }
}
