package com.graphrag.reviewer.persistence;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface IndexingJobRepository extends JpaRepository<IndexingJobEntity, UUID> {

    Optional<IndexingJobEntity> findFirstByRepositoryIdOrderByCreatedAtDesc(String repositoryId);

    boolean existsByRepositoryIdAndStatusIn(String repositoryId, Collection<JobStatus> statuses);
}
