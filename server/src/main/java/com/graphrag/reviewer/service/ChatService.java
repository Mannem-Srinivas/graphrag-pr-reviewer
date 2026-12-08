package com.graphrag.reviewer.service;

import com.graphrag.reviewer.ai.AiErrors;
import com.graphrag.reviewer.ai.CitationExtractor;
import com.graphrag.reviewer.ai.ChatContext;
import com.graphrag.reviewer.ai.ChatStreamer;
import com.graphrag.reviewer.ai.CodebaseRetriever;
import com.graphrag.reviewer.config.ChatProperties;
import com.graphrag.reviewer.dto.ChatConversationResponse;
import com.graphrag.reviewer.dto.ChatEvents;
import com.graphrag.reviewer.dto.ChatMessageResponse;
import com.graphrag.reviewer.dto.ChatRequest;
import com.graphrag.reviewer.exception.ConflictException;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.persistence.ChatConversationEntity;
import com.graphrag.reviewer.persistence.ChatConversationRepository;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.io.Resource;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import reactor.util.retry.Retry;

/**
 * Streaming question answering over an indexed repository.
 *
 * <p>Validation, conversation lookup and GraphRAG retrieval happen <em>before</em> the stream starts, so
 * a bad request still gets a normal 4xx {@code ProblemDetail}. Then the answer streams as SSE.
 *
 * <p>Memory is managed explicitly instead of through {@code MessageChatMemoryAdvisor}: only the user's
 * question and the final answer are stored, never the retrieved code (which is re-retrieved per question
 * and would bloat every later prompt), and nothing is stored when generation fails, so a failed turn
 * leaves no dangling question in the history. A 429/503 is retried with backoff only while no token has
 * been sent yet; after that a retry would duplicate text on the client.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int TITLE_LENGTH = 80;

    private final ChatStreamer streamer;
    private final ChatMemory chatMemory;
    private final ChatMemoryRepository chatMemoryRepository;
    private final ChatConversationRepository conversations;
    private final CodeRepositoryRepository repositories;
    private final GraphTraversalRepository graph;
    private final CodebaseRetriever retriever;
    private final ChatProperties properties;
    private final PromptTemplate systemTemplate;
    private final String model;

    public ChatService(ChatStreamer streamer, ChatMemory chatMemory, ChatMemoryRepository chatMemoryRepository,
                       ChatConversationRepository conversations, CodeRepositoryRepository repositories,
                       GraphTraversalRepository graph, CodebaseRetriever retriever, ChatProperties properties,
                       @Value("classpath:prompts/chat-system.st") Resource systemPrompt,
                       @Value("${app.review.model}") String model) {
        this.streamer = streamer;
        this.chatMemory = chatMemory;
        this.chatMemoryRepository = chatMemoryRepository;
        this.conversations = conversations;
        this.repositories = repositories;
        this.graph = graph;
        this.retriever = retriever;
        this.properties = properties;
        this.systemTemplate = new PromptTemplate(read(systemPrompt));
        this.model = model;
    }

    public Flux<ServerSentEvent<Object>> chat(ChatRequest request) {
        String question = request.message().strip();
        if (question.length() > properties.maxQuestionChars()) {
            throw new IllegalArgumentException("Message is longer than " + properties.maxQuestionChars() + " characters");
        }
        ChatConversationEntity conversation = resolveConversation(request, question);
        UUID conversationId = conversation.getId();
        ChatContext context = retriever.retrieve(request.repoId(), question);

        List<Message> messages = new ArrayList<>();
        messages.add(new SystemMessage(systemTemplate.render(Map.of("repository", request.repoId(), "context", context.text()))));
        messages.addAll(chatMemory.get(conversationId.toString()));
        messages.add(new UserMessage(question));

        long started = System.nanoTime();
        StringBuilder answer = new StringBuilder();
        AtomicBoolean streaming = new AtomicBoolean();

        Flux<ServerSentEvent<Object>> tokens = Flux.defer(() -> streamer.stream(messages))
                .doOnNext(text -> streaming.set(true))
                .retryWhen(Retry.backoff(properties.maxRateLimitRetries(), properties.rateLimitInitialBackoff())
                        .filter(e -> !streaming.get() && AiErrors.isRateLimitOrOverload(e) && !AiErrors.isDailyQuotaExhausted(e))
                        .onRetryExhaustedThrow((spec, signal) -> signal.failure()))
                .filter(text -> text != null && !text.isEmpty())
                .map(text -> {
                    answer.append(text);
                    return event("token", new ChatEvents.Token(text));
                });

        Mono<ServerSentEvent<Object>> done = Mono.fromCallable(() -> {
            String text = answer.toString();
            chatMemory.add(conversationId.toString(), List.of(new UserMessage(question), new AssistantMessage(text)));
            touch(conversationId);
            long elapsed = (System.nanoTime() - started) / 1_000_000;
            log.info("Chat answer for conversation {}: {} chars, {} sources, {} ms", conversationId, text.length(),
                    context.sources().size(), elapsed);
            return event("done", new ChatEvents.Done(conversationId, model, elapsed,
                    CitationExtractor.extract(text, context.sources())));
        });

        return Flux.concat(
                        Flux.just(event("meta", new ChatEvents.Meta(conversationId, context.sources()))),
                        tokens,
                        done)
                .onErrorResume(e -> {
                    Throwable cause = NestedExceptionUtils.getMostSpecificCause(e);
                    log.warn("Chat generation failed for conversation {}: {}{}", conversationId, e,
                            cause == e ? "" : " (cause: " + cause + ")");
                    return Flux.just(event("error", new ChatEvents.Error(describe(e))));
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Transactional(readOnly = true)
    public List<ChatConversationResponse> listConversations(String repositoryId) {
        List<ChatConversationEntity> found = repositoryId == null || repositoryId.isBlank()
                ? conversations.findTop50ByOrderByUpdatedAtDesc()
                : conversations.findTop50ByRepositoryIdOrderByUpdatedAtDesc(repositoryId);
        return found.stream().map(ChatConversationResponse::from).toList();
    }

    /** The full stored history (not just the window the model sees). */
    public List<ChatMessageResponse> messages(UUID conversationId) {
        requireConversation(conversationId);
        return chatMemoryRepository.findByConversationId(conversationId.toString()).stream()
                .filter(m -> m.getMessageType() == MessageType.USER || m.getMessageType() == MessageType.ASSISTANT)
                .map(m -> new ChatMessageResponse(m.getMessageType() == MessageType.USER ? "user" : "assistant", m.getText()))
                .toList();
    }

    @Transactional
    public void deleteConversation(UUID conversationId) {
        requireConversation(conversationId);
        chatMemoryRepository.deleteByConversationId(conversationId.toString());
        conversations.deleteById(conversationId);
    }

    private ChatConversationEntity resolveConversation(ChatRequest request, String question) {
        if (request.conversationId() != null) {
            ChatConversationEntity existing = requireConversation(request.conversationId());
            if (!existing.getRepositoryId().equals(request.repoId())) {
                throw new IllegalArgumentException("Conversation " + existing.getId() + " belongs to repository "
                        + existing.getRepositoryId());
            }
            return existing;
        }
        if (!repositories.existsById(request.repoId())) {
            throw new ResourceNotFoundException("Repository " + request.repoId() + " is not registered");
        }
        if (graph.stats(request.repoId()).methods() == 0) {
            throw new ConflictException("Repository " + request.repoId() + " has not been indexed yet");
        }
        String title = question.length() <= TITLE_LENGTH ? question : question.substring(0, TITLE_LENGTH - 1) + "…";
        return conversations.save(new ChatConversationEntity(UUID.randomUUID(), request.repoId(), title.replaceAll("\\s+", " ")));
    }

    private ChatConversationEntity requireConversation(UUID id) {
        return conversations.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation " + id + " not found"));
    }

    private void touch(UUID conversationId) {
        conversations.findById(conversationId).ifPresent(c -> {
            c.touch();
            conversations.save(c);
        });
    }

    static String describe(Throwable e) {
        if (AiErrors.isDailyQuotaExhausted(e)) {
            return "The Gemini free-tier daily quota is used up. Try again tomorrow.";
        }
        if (AiErrors.isRateLimitOrOverload(e)) {
            return "Gemini is rate limiting or overloaded. Wait a minute and try again.";
        }
        if (AiErrors.isNonRetryableClientError(e)) {
            return "Gemini rejected the request. Check GEMINI_API_KEY and GEMINI_CHAT_MODEL on the server.";
        }
        return "The answer could not be generated. Check the server logs.";
    }

    private static ServerSentEvent<Object> event(String name, Object data) {
        return ServerSentEvent.<Object>builder(data).event(name).build();
    }

    private static String read(Resource resource) {
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read prompt template " + resource, e);
        }
    }
}
