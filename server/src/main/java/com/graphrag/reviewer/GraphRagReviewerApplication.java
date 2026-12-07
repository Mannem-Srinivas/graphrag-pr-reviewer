package com.graphrag.reviewer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the GraphRAG PR reviewer backend.
 *
 * <p>The backend deliberately uses two stores: Neo4j holds the code knowledge graph and its vector
 * index (what the code <em>is</em>), while PostgreSQL holds operational records such as indexing jobs,
 * review audit logs and webhook deliveries (what <em>happened</em>). Keeping them apart lets each be
 * queried with the model it is good at — graph traversal versus relational filtering and auditing.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GraphRagReviewerApplication {

    public static void main(String[] args) {
        SpringApplication.run(GraphRagReviewerApplication.class, args);
    }
}
