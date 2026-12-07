package com.graphrag.reviewer.ai;

import com.google.genai.Client;
import com.google.genai.ResponseStream;
import com.google.genai.types.Candidate;
import com.google.genai.types.Content;
import com.google.genai.types.GenerateContentConfig;
import com.google.genai.types.GenerateContentResponse;
import com.google.genai.types.Part;
import com.google.genai.types.ThinkingConfig;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/**
 * Streams Gemini answers through the Google GenAI SDK client that Spring AI already configures
 * (Developer API key, never Vertex).
 *
 * <p>Why not {@code ChatClient.stream()}: Spring AI 1.1.8's {@code GoogleGenAiChatModel.internalStream}
 * calls {@code response.modelVersion().get()} on every streamed chunk, and current Gemini models
 * (verified with {@code gemini-3.5-flash-lite}, 2026-12-07) omit {@code modelVersion} from chunks, so every
 * stream fails with {@code NoSuchElementException}. Blocking calls are unaffected, so reviews keep using
 * {@code ChatClient}. This adapter is small and replaceable once the upstream bug is fixed: chat memory
 * and message types stay Spring AI's.
 *
 * <p>Thought-summary parts (from thinking models) are dropped; only answer text is streamed.
 */
@Component
public class GeminiChatStreamer implements ChatStreamer {

    private final Client client;
    private final String model;
    private final GenerateContentConfig baseConfig;

    public GeminiChatStreamer(Client googleGenAiClient,
                              @Value("${spring.ai.google.genai.chat.options.model}") String model,
                              @Value("${spring.ai.google.genai.chat.options.temperature:0.2}") double temperature,
                              @Value("${spring.ai.google.genai.chat.options.max-output-tokens:8192}") int maxOutputTokens,
                              @Value("${spring.ai.google.genai.chat.options.thinking-budget:512}") int thinkingBudget) {
        this.client = googleGenAiClient;
        this.model = model;
        this.baseConfig = GenerateContentConfig.builder()
                .temperature((float) temperature)
                .maxOutputTokens(maxOutputTokens)
                .thinkingConfig(ThinkingConfig.builder().thinkingBudget(thinkingBudget))
                .build();
    }

    @Override
    public Flux<String> stream(List<Message> messages) {
        String system = messages.stream()
                .filter(m -> m.getMessageType() == MessageType.SYSTEM)
                .map(Message::getText)
                .collect(Collectors.joining("\n\n"));
        List<Content> contents = new ArrayList<>();
        for (Message message : messages) {
            if (message.getMessageType() == MessageType.USER || message.getMessageType() == MessageType.ASSISTANT) {
                contents.add(Content.builder()
                        .role(message.getMessageType() == MessageType.USER ? "user" : "model")
                        .parts(List.of(Part.fromText(message.getText())))
                        .build());
            }
        }
        GenerateContentConfig config = system.isBlank() ? baseConfig
                : baseConfig.toBuilder().systemInstruction(Content.fromParts(Part.fromText(system))).build();

        return Flux.using(
                () -> client.models.generateContentStream(model, contents, config),
                Flux::fromIterable,
                ResponseStream::close)
                .map(GeminiChatStreamer::answerText)
                .filter(text -> !text.isEmpty());
    }

    static String answerText(GenerateContentResponse response) {
        return response.candidates().orElse(List.of()).stream()
                .findFirst()
                .flatMap(Candidate::content)
                .flatMap(Content::parts)
                .orElse(List.of())
                .stream()
                .filter(part -> !part.thought().orElse(false))
                .map(part -> part.text().orElse(""))
                .collect(Collectors.joining());
    }
}
