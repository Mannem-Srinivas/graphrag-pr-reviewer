package com.graphrag.reviewer.controller;

import com.graphrag.reviewer.dto.ChatConversationResponse;
import com.graphrag.reviewer.dto.ChatMessageResponse;
import com.graphrag.reviewer.dto.ChatRequest;
import com.graphrag.reviewer.service.ChatService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/**
 * Codebase chat. {@code POST /api/chat} answers with Server-Sent Events ({@code meta}, {@code token}…,
 * {@code done} | {@code error}). It is a POST, not a GET for {@code EventSource}, because the question can
 * be long and should not end up in URLs and access logs; the client reads the stream with {@code fetch}.
 * Spring MVC streams the {@code Flux} on a servlet async request, so no request thread is held while the
 * model generates.
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chat;

    public ChatController(ChatService chat) {
        this.chat = chat;
    }

    @PostMapping
    public Flux<ServerSentEvent<Object>> chat(@Valid @RequestBody ChatRequest request) {
        return chat.chat(request);
    }

    @GetMapping("/conversations")
    public List<ChatConversationResponse> conversations(@RequestParam(required = false) String repositoryId) {
        return chat.listConversations(repositoryId);
    }

    @GetMapping("/conversations/{id}/messages")
    public List<ChatMessageResponse> messages(@PathVariable UUID id) {
        return chat.messages(id);
    }

    @DeleteMapping("/conversations/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        chat.deleteConversation(id);
        return ResponseEntity.noContent().build();
    }
}
