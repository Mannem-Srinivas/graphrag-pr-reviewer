package com.graphrag.reviewer.persistence;

import com.graphrag.reviewer.ai.RiskLevel;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PullRequestReviewRepository extends JpaRepository<PullRequestReviewEntity, UUID> {

    /**
     * Dashboard filter. Repository and risk are optional ({@code null} ignores them); the time window
     * is required — callers default it to {@link Instant#EPOCH} and a far-future instant — because a
     * {@code :param IS NULL} test on a timestamp parameter cannot be typed reliably by PostgreSQL.
     */
    @Query("""
            SELECT r FROM PullRequestReviewEntity r
            WHERE (:repositoryId IS NULL OR r.repositoryId = :repositoryId)
              AND (:riskLevel IS NULL OR r.riskLevel = :riskLevel)
              AND r.createdAt >= :from
              AND r.createdAt < :to
            ORDER BY r.createdAt DESC""")
    Page<PullRequestReviewEntity> search(
            @Param("repositoryId") String repositoryId,
            @Param("riskLevel") RiskLevel riskLevel,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);

    /** Loads a review with its comments in one query (avoids N+1 when rendering the detail view). */
    @EntityGraph(attributePaths = "comments")
    Optional<PullRequestReviewEntity> findWithCommentsById(UUID id);
}
