package com.graphrag.reviewer.graph;

import java.time.Instant;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/**
 * {@code (:Repository)} root of one indexed GitHub repository's code graph.
 *
 * <p>The id is deterministic ({@code owner~name}, lower-cased) so re-indexing the same repository
 * upserts with {@code MERGE} rather than creating a duplicate graph. {@code ~} is used as the separator
 * because it can never appear in a GitHub owner or repository name and is URL-safe, so the id can be
 * used directly as a path segment ({@code /api/repos/acme~shop/jobs/latest}).
 */
@Node("Repository")
public record RepositoryNode(
        @Id String id,
        String url,
        String owner,
        String name,
        String defaultBranch,
        Instant lastIndexedAt,
        String lastCommitSha) {

    public static String idFor(String owner, String name) {
        return (owner + "~" + name).toLowerCase(java.util.Locale.ROOT);
    }
}
