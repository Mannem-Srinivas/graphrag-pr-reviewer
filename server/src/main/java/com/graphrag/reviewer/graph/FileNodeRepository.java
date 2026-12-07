package com.graphrag.reviewer.graph;

import java.util.List;
import java.util.Optional;
import org.springframework.data.neo4j.repository.Neo4jRepository;

public interface FileNodeRepository extends Neo4jRepository<FileNode, String> {

    Optional<FileNode> findByRepoIdAndPath(String repoId, String path);

    List<FileNode> findByRepoId(String repoId);
}
