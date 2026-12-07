package com.graphrag.reviewer.dto;

import java.util.List;
import java.util.UUID;

/**
 * Payloads of the chat Server-Sent Events, in the order they are sent:
 * {@code meta} (once), {@code token} (many), then {@code done} or {@code error} (once).
 * Tokens are wrapped in JSON so newlines inside them survive SSE framing.
 */
public final class ChatEvents {

    private ChatEvents() {
    }

    public record Meta(UUID conversationId, List<ChatSource> sources) {
    }

    public record Token(String text) {
    }

    public record Done(UUID conversationId, String model, long elapsedMs, List<ChatCitation> citations) {
    }

    public record Error(String message) {
    }
}
