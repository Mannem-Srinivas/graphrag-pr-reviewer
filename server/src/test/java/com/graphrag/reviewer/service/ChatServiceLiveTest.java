package com.graphrag.reviewer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.genai.Client;
import com.graphrag.reviewer.ai.ChatContext;
import com.graphrag.reviewer.ai.CodebaseRetriever;
import com.graphrag.reviewer.ai.GeminiChatStreamer;
import com.graphrag.reviewer.config.ChatProperties;
import com.graphrag.reviewer.dto.ChatEvents;
import com.graphrag.reviewer.dto.ChatRequest;
import com.graphrag.reviewer.dto.ChatSource;
import com.graphrag.reviewer.graph.GraphNodeKind;
import com.graphrag.reviewer.graph.GraphStats;
import com.graphrag.reviewer.graph.GraphTraversalRepository;
import com.graphrag.reviewer.persistence.ChatConversationRepository;
import com.graphrag.reviewer.persistence.CodeRepositoryRepository;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.codec.ServerSentEvent;

/** Opt-in smoke test of streaming chat against the real Gemini API ({@code GEMINI_LIVE_TEST=true}). */
@EnabledIfEnvironmentVariable(named = "GEMINI_LIVE_TEST", matches = "true")
class ChatServiceLiveTest {

    @Test
    void streamsACitedAnswer() {
        String model = System.getenv().getOrDefault("GEMINI_CHAT_MODEL", "gemini-3.5-flash-lite");
        GeminiChatStreamer streamer = new GeminiChatStreamer(
                Client.builder().apiKey(System.getenv("GEMINI_API_KEY")).build(), model, 0.2, 2048, 256);
        CodebaseRetriever retriever = mock(CodebaseRetriever.class);
        ChatSource source = new ChatSource(1, "r:avg", GraphNodeKind.METHOD, "Calc.average(int,int)",
                "src/main/java/Calc.java", 3, 5, 0.9, "semantic");
        when(retriever.retrieve(any(), any())).thenReturn(new ChatContext("""
                Source src/main/java/Calc.java:3-5 — Calc.average(int,int) (semantic match 0.90)
                ```java
                int average(int total, int count) {
                    return count == 0 ? 0 : total / count;
                }
                ```
                """, List.of(source)));
        CodeRepositoryRepository repositories = mock(CodeRepositoryRepository.class);
        when(repositories.existsById("acme~calc")).thenReturn(true);
        GraphTraversalRepository graph = mock(GraphTraversalRepository.class);
        when(graph.stats("acme~calc")).thenReturn(new GraphStats(1, 1, 1, 0, 0));
        ChatConversationRepository conversations = mock(ChatConversationRepository.class);
        when(conversations.save(any())).thenAnswer(inv -> inv.getArgument(0));
        InMemoryChatMemoryRepository memory = new InMemoryChatMemoryRepository();

        ChatService service = new ChatService(streamer,
                MessageWindowChatMemory.builder().chatMemoryRepository(memory).build(), memory, conversations,
                repositories, graph, retriever, new ChatProperties(5, 50, 6000, 10, 4000, 2, Duration.ofSeconds(5)),
                new ClassPathResource("prompts/chat-system.st"), model);

        List<ServerSentEvent<Object>> events = service.chat(
                new ChatRequest("acme~calc", null, "What does average return when count is zero?")).collectList().block();

        assertThat(events.get(events.size() - 1).event()).isEqualTo("done");
        ChatEvents.Done done = (ChatEvents.Done) events.get(events.size() - 1).data();
        String answer = events.stream().filter(e -> "token".equals(e.event()))
                .map(e -> ((ChatEvents.Token) e.data()).text()).reduce("", String::concat);
        System.out.println("Live chat (" + events.size() + " events): " + answer + "\nCitations: " + done.citations());
        assertThat(answer).contains("0")
                .contains("src/main/java/Calc.java:")
                .doesNotContainPattern("\\[\\d+]");
        assertThat(done.citations()).anySatisfy(c -> assertThat(c.verified()).isTrue());
    }
}
