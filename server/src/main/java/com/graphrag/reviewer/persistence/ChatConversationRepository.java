package com.graphrag.reviewer.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatConversationRepository extends JpaRepository<ChatConversationEntity, UUID> {

    List<ChatConversationEntity> findTop50ByRepositoryIdOrderByUpdatedAtDesc(String repositoryId);

    List<ChatConversationEntity> findTop50ByOrderByUpdatedAtDesc();
}
