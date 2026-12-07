package com.graphrag.reviewer.graph;

/**
 * Directed edge between two {@link GraphNodeView}s.
 *
 * @param type relationship type, e.g. {@code CALLS}, {@code EXTENDS}, {@code IMPLEMENTS}, {@code HAS_METHOD}, {@code IMPORTS}
 * @param resolved for {@code CALLS}: whether the symbol solver resolved the call; {@code null} otherwise
 */
public record GraphEdgeView(String source, String target, String type, Boolean resolved) {
}
