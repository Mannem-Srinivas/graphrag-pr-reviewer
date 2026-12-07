package com.graphrag.reviewer.config;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Conversation memory: a sliding window over messages persisted in PostgreSQL by Spring AI's
 * {@code JdbcChatMemoryRepository}. The window keeps prompts small (free-tier token limits) while the
 * full history survives restarts; only the window is replayed to the model.
 */
@Configuration(proxyBeanMethods = false)
public class ChatMemoryConfig {

    @Bean
    ChatMemory chatMemory(ChatMemoryRepository chatMemoryRepository, ChatProperties properties) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(chatMemoryRepository)
                .maxMessages(properties.memoryMessages())
                .build();
    }
}
