package com.graphrag.reviewer.graph;

import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/**
 * {@code (:File)} — one Java source file, identified by {@code repoId + ":" + path}.
 *
 * <p>{@code repoId} is denormalised onto the node so per-repository lookups hit the composite
 * {@code (repoId, path)} index directly instead of traversing from the repository root.
 */
@Node("File")
public record FileNode(
        @Id String id,
        String repoId,
        String path,
        String packageName,
        String contentHash) {

    public static String idFor(String repoId, String path) {
        return repoId + ":" + path;
    }
}
