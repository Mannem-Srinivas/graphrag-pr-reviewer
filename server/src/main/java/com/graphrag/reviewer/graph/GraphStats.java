package com.graphrag.reviewer.graph;

/** Size of one repository's graph, shown on the Repositories dashboard. */
public record GraphStats(long files, long classes, long methods, long callEdges, long resolvedCallEdges) {

    /** Share of call edges the symbol solver resolved exactly, 0–100. */
    public double resolvedPercent() {
        return callEdges == 0 ? 0.0 : Math.round(resolvedCallEdges * 1000.0 / callEdges) / 10.0;
    }
}
