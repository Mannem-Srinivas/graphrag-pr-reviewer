package com.graphrag.reviewer.graph;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Component;

/**
 * Creates the graph's uniqueness constraints and lookup indexes when the application starts.
 *
 * <p>Uniqueness constraints on {@code id} do two jobs: they stop duplicate nodes if two writers race,
 * and they give {@code MERGE (n:Label {id: ...})} an index to use, which keeps batched upserts fast.
 * Composite indexes cover the per-repository lookups used during review (methods by file, calls
 * matched by name). Every statement uses {@code IF NOT EXISTS}, so this is safe on every startup and
 * needs no migration tool. All of these work on Neo4j Community Edition (node-key constraints, which
 * are Enterprise-only, are deliberately avoided). The vector index is created separately by Spring AI's
 * {@code Neo4jVectorStore} ({@code initialize-schema}).
 */
@Component
public class GraphSchemaInitializer implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(GraphSchemaInitializer.class);

    static final List<String> STATEMENTS = List.of(
            "CREATE CONSTRAINT repository_id_unique IF NOT EXISTS FOR (n:Repository) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT file_id_unique IF NOT EXISTS FOR (n:File) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT class_id_unique IF NOT EXISTS FOR (n:Class) REQUIRE n.id IS UNIQUE",
            "CREATE CONSTRAINT method_id_unique IF NOT EXISTS FOR (n:Method) REQUIRE n.id IS UNIQUE",
            "CREATE INDEX file_repo_path IF NOT EXISTS FOR (n:File) ON (n.repoId, n.path)",
            "CREATE INDEX class_repo_name IF NOT EXISTS FOR (n:Class) ON (n.repoId, n.name)",
            "CREATE INDEX class_repo_file IF NOT EXISTS FOR (n:Class) ON (n.repoId, n.filePath)",
            "CREATE INDEX method_repo_file IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.filePath)",
            "CREATE INDEX method_repo_name IF NOT EXISTS FOR (n:Method) ON (n.repoId, n.name)");

    private final Neo4jClient neo4jClient;

    public GraphSchemaInitializer(Neo4jClient neo4jClient) {
        this.neo4jClient = neo4jClient;
    }

    @Override
    public void afterPropertiesSet() {
        STATEMENTS.forEach(statement -> neo4jClient.query(statement).run());
        neo4jClient.query("CALL db.awaitIndexes(300)").run();
        log.info("Neo4j graph schema ready ({} constraints/indexes ensured)", STATEMENTS.size());
    }
}
