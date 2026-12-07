package com.graphrag.reviewer.graph;

import java.util.List;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/**
 * {@code (:Class)} — a type declaration (class, interface, enum or record), identified by
 * {@code repoId + ":" + fullName}. Nested types are separate nodes declared by the same file.
 *
 * <p>{@code filePath} is denormalised so retrieval can cite a location without an extra hop.
 */
@Node("Class")
public record ClassNode(
        @Id String id,
        String repoId,
        String filePath,
        String name,
        String fullName,
        ClassKind kind,
        List<String> annotations,
        int startLine,
        int endLine) {

    public static String idFor(String repoId, String fullName) {
        return repoId + ":" + fullName;
    }
}
