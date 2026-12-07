package com.graphrag.reviewer.graph;

import java.util.List;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/**
 * {@code (:Method)} — a method or constructor, identified by {@code repoId + ":" + fqSignature}
 * (for example {@code github:acme/shop:com.acme.OrderService.place(java.lang.String,int)}).
 *
 * <p>The same id is used as the {@code nodeId} metadata of the method's embedding document; that
 * shared key is what joins vector hits back to the graph. {@code contentHash} lets the indexer
 * skip re-embedding methods whose body has not changed.
 */
@Node("Method")
public record MethodNode(
        @Id String id,
        String repoId,
        String filePath,
        String name,
        String signature,
        String fqSignature,
        String returnType,
        List<String> parameters,
        List<String> annotations,
        int startLine,
        int endLine,
        String contentHash,
        String summary) {

    public static String idFor(String repoId, String fqSignature) {
        return repoId + ":" + fqSignature;
    }
}
