package com.graphrag.reviewer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.genai.errors.ApiException;
import com.graphrag.reviewer.ai.ChatContext;
import com.graphrag.reviewer.ai.CodebaseRetriever;
import com.graphrag.reviewer.config.ChatProperties;
import com.graphrag.reviewer.dto.ChatEvents;
import com.graphrag.reviewer.dto.ChatRequest;
import com.graphrag.reviewer.dto.ChatSource;
import com.graphrag.reviewer.exception.ConflictException;
import com.graphrag.reviewer.exception.ResourceNotFoundException;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphStats;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.persistence.ChatConversationEntity;
import com.graphrag.reviewer.persistence.ChatConversationRepository;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;

class ChatServiceTest {

    private final ChatModel chatModel = mock(ChatModel.class);
    private final InMemoryChatMemoryRepository memoryRepository = new InMemoryChatMemoryRepository();
    private final ChatMemory memory = MessageWindowChatMemory.builder().chatMemoryRepository(memoryRepository).maxMessages(10).build();
    private final ChatConversationRepository conversations = mock(ChatConversationRepository.class);
    private final CodeRepositoryRepository repositories = mock(CodeRepositoryRepository.class);
    private final GraphTraversalRepository graph = mock(GraphTraversalRepository.class);
    private final CodebaseRetriever retriever = mock(CodebaseRetriever.class);
    private ChatService service;

    private final ChatSource source = new ChatSource(1, "r:place", GraphNodeKind.METHOD, "OrderService.place",
            "src/OrderService.java", 20, 30, 0.9, "semantic");

    @BeforeEach
    void setUp() {
        service = new ChatService(messages -> chatModel.stream(new Prompt(messages)).map(r -> r.getResult().getOutput().getText()), memory, memoryRepository, conversations, repositories,
                graph, retriever, new ChatProperties(5, 50, 6000, 10, 100, 2, Duration.ofMillis(1)),
                new ClassPathResource("prompts/chat-system.st"), "gemini-test");
        when(repositories.existsById("acme~shop")).thenReturn(true);
        when(graph.stats("acme~shop")).thenReturn(new GraphStats(1, 1, 1, 0, 0));
        when(conversations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(retriever.retrieve(any(), any())).thenReturn(new ChatContext("Source src/OrderService.java:20-30 — place {code}", List.of(source)));
    }

    private static Flux<ChatResponse> streamOf(String... chunks) {
        return Flux.fromArray(chunks).map(c -> new ChatResponse(List.of(new Generation(new AssistantMessage(c)))));
    }

    @Test
    void streamsMetaTokensAndDoneThenStoresOnlyQuestionAndAnswer() {
        when(chatModel.stream(any(Prompt.class))).thenReturn(streamOf("Orders are placed in ", "`src/OrderService.java:22`", "."));

        List<ServerSentEvent<Object>> events = service.chat(new ChatRequest("acme~shop", null, "How are orders placed?"))
                .collectList().block();

        assertThat(events).extracting(ServerSentEvent::event).containsExactly("meta", "token", "token", "token", "done");
        ChatEvents.Meta meta = (ChatEvents.Meta) events.get(0).data();
        assertThat(meta.sources()).containsExactly(source);
        ChatEvents.Done done = (ChatEvents.Done) events.get(4).data();
        assertThat(done.conversationId()).isEqualTo(meta.conversationId());
        assertThat(done.citations()).singleElement().satisfies(c -> assertThat(c.verified()).isTrue());

        List<Message> stored = memoryRepository.findByConversationId(meta.conversationId().toString());
        assertThat(stored).extracting(Message::getMessageType).containsExactly(MessageType.USER, MessageType.ASSISTANT);
        assertThat(stored.get(0).getText()).isEqualTo("How are orders placed?");
        assertThat(stored.get(1).getText()).isEqualTo("Orders are placed in `src/OrderService.java:22`.");

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(prompt.capture());
        assertThat(prompt.getValue().getInstructions().get(0).getText()).contains("acme~shop", "place {code}");
    }

    @Test
    void replaysHistoryOfAnExistingConversation() {
        UUID id = UUID.randomUUID();
        when(conversations.findById(id)).thenReturn(Optional.of(new ChatConversationEntity(id, "acme~shop", "t")));
        memory.add(id.toString(), List.of(new org.springframework.ai.chat.messages.UserMessage("first?"), new AssistantMessage("first!")));
        when(chatModel.stream(any(Prompt.class))).thenReturn(streamOf("second!"));

        service.chat(new ChatRequest("acme~shop", id, "second?")).collectList().block();

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(prompt.capture());
        assertThat(prompt.getValue().getInstructions()).extracting(Message::getText)
                .containsSubsequence("first?", "first!", "second?");
        assertThat(memoryRepository.findByConversationId(id.toString())).hasSize(4);
    }

    @Test
    void retriesRateLimitBeforeFirstTokenAndReportsErrorsWithoutStoringAnything() {
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.error(new ApiException(429, "RESOURCE_EXHAUSTED", "slow down")))
                .thenReturn(streamOf("ok"));

        List<ServerSentEvent<Object>> retried = service.chat(new ChatRequest("acme~shop", null, "q")).collectList().block();
        assertThat(retried).extracting(ServerSentEvent::event).containsExactly("meta", "token", "done");

        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.error(new ApiException(429, "RESOURCE_EXHAUSTED", "GenerateRequestsPerDay quota")));
        List<ServerSentEvent<Object>> failed = service.chat(new ChatRequest("acme~shop", null, "q2")).collectList().block();
        assertThat(failed).extracting(ServerSentEvent::event).containsExactly("meta", "error");
        assertThat(((ChatEvents.Error) failed.get(1).data()).message()).contains("daily quota");
        UUID failedConversation = ((ChatEvents.Meta) failed.get(0).data()).conversationId();
        assertThat(memoryRepository.findByConversationId(failedConversation.toString())).isEmpty();
    }

    @Test
    void doesNotRetryOnceTokensHaveBeenSent() {
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(streamOf("partial").concatWith(Flux.error(new ApiException(503, "UNAVAILABLE", "overloaded"))));

        List<ServerSentEvent<Object>> events = service.chat(new ChatRequest("acme~shop", null, "q")).collectList().block();

        assertThat(events).extracting(ServerSentEvent::event).containsExactly("meta", "token", "error");
    }

    @Test
    void validatesBeforeStreaming() {
        when(repositories.existsById("missing")).thenReturn(false);
        when(repositories.existsById("empty")).thenReturn(true);
        when(graph.stats("empty")).thenReturn(new GraphStats(0, 0, 0, 0, 0));
        UUID other = UUID.randomUUID();
        when(conversations.findById(other)).thenReturn(Optional.of(new ChatConversationEntity(other, "acme~other", "t")));

        assertThatThrownBy(() -> service.chat(new ChatRequest("missing", null, "q"))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.chat(new ChatRequest("empty", null, "q"))).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.chat(new ChatRequest("acme~shop", other, "q"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.chat(new ChatRequest("acme~shop", null, "x".repeat(101))))
                .isInstanceOf(IllegalArgumentException.class);
        verify(chatModel, never()).stream(any(Prompt.class));
    }
}
