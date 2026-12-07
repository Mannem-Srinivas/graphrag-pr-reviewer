package com.graphrag.reviewer.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CodeRepositoryRepository extends JpaRepository<CodeRepositoryEntity, String> {

    Optional<CodeRepositoryEntity> findByUrl(String url);
}
