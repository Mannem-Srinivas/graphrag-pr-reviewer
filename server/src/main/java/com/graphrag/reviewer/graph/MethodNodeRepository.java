package com.graphrag.reviewer.graph;

import java.util.List;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.data.neo4j.repository.query.Query;
import org.springframework.data.repository.query.Param;

public interface MethodNodeRepository extends Neo4jRepository<MethodNode, String> {

    List<MethodNode> findByRepoIdAndFilePathOrderByStartLine(String repoId, String filePath);

    /** Methods of one file whose line span overlaps {@code [startLine, endLine]} (inclusive). */
    @Query("""
            MATCH (m:Method {repoId: $repoId, filePath: $filePath})
            WHERE m.startLine <= $endLine AND m.endLine >= $startLine
            RETURN m ORDER BY m.startLine""")
    List<MethodNode> findOverlapping(
            @Param("repoId") String repoId,
            @Param("filePath") String filePath,
            @Param("startLine") int startLine,
            @Param("endLine") int endLine);

}
