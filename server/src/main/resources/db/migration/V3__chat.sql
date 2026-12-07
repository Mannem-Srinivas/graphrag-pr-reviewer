-- Phase 6: codebase chat.
-- Spring AI's JDBC chat memory table, copied from spring-ai-model-chat-memory-repository-jdbc 1.1.x
-- (schema-postgresql.sql) so Flyway owns every table; Spring AI's own initializer is disabled.
CREATE TABLE IF NOT EXISTS SPRING_AI_CHAT_MEMORY (
    conversation_id VARCHAR(36) NOT NULL,
    content         TEXT        NOT NULL,
    type            VARCHAR(10) NOT NULL CHECK (type IN ('USER', 'ASSISTANT', 'SYSTEM', 'TOOL')),
    "timestamp"     TIMESTAMP   NOT NULL
);

CREATE INDEX IF NOT EXISTS SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_TIMESTAMP_IDX
    ON SPRING_AI_CHAT_MEMORY (conversation_id, "timestamp");

-- Conversation metadata (which repository, a title for the sidebar). Messages live in the table above.
CREATE TABLE chat_conversation (
    id            UUID PRIMARY KEY,
    repository_id VARCHAR(200) NOT NULL REFERENCES code_repository (id) ON DELETE CASCADE,
    title         VARCHAR(200) NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX idx_chat_conversation_repo_updated ON chat_conversation (repository_id, updated_at DESC);
