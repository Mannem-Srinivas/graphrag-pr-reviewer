package com.graphrag.reviewer.persistence;

/** Progress counters of an indexing job. */
public record IndexingCounts(
        int filesTotal,
        int filesParsed,
        int filesSkipped,
        int classes,
        int methods,
        int methodsEmbedded,
        int callEdges,
        int resolvedCallEdges) {

    public static IndexingCounts zero() {
        return new IndexingCounts(0, 0, 0, 0, 0, 0, 0, 0);
    }
}
