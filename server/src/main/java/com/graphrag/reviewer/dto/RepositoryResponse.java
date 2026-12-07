package com.graphrag.reviewer.dto;

import com.graphrag.reviewer.graph.GraphStats;
import com.graphrag.reviewer.persistence.CodeRepositoryEntity;
import java.time.Instant;

/** A registered repository with its latest indexing job and current graph size. */
public record RepositoryResponse(
        String id,
        String url,
        String owner,
        String name,
        String defaultBranch,
        String lastCommitSha,
        Instant lastIndexedAt,
        IndexingJobResponse latestJob,
        GraphStatsResponse graph) {

    public record GraphStatsResponse(long files, long classes, long methods, long callEdges, long resolvedCallEdges,
                                     double resolvedPercent) {

        public static GraphStatsResponse from(GraphStats stats) {
            return new GraphStatsResponse(stats.files(), stats.classes(), stats.methods(), stats.callEdges(),
                    stats.resolvedCallEdges(), stats.resolvedPercent());
        }
    }

    public static RepositoryResponse from(CodeRepositoryEntity repo, IndexingJobResponse latestJob, GraphStats stats) {
        return new RepositoryResponse(repo.getId(), repo.getUrl(), repo.getOwner(), repo.getName(),
                repo.getDefaultBranch(), repo.getLastCommitSha(), repo.getLastIndexedAt(), latestJob,
                GraphStatsResponse.from(stats));
    }
}
