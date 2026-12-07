package com.graphrag.reviewer.graph;

import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

public interface RepositoryNodeRepository extends Neo4jRepository<RepositoryNode, String> {

    Optional<RepositoryNode> findByUrl(String url);
}
