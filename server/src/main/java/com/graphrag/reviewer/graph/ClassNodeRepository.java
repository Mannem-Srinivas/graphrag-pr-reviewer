package com.graphrag.reviewer.graph;

import java.util.List;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

public interface ClassNodeRepository extends Neo4jRepository<ClassNode, String> {

    Optional<ClassNode> findByRepoIdAndFullName(String repoId, String fullName);

    List<ClassNode> findByRepoIdAndFilePath(String repoId, String filePath);
}
