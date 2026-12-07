package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.genai.errors.ApiException;
import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.config.ReviewProperties;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

class ReviewGeneratorTest {

    private static final String VALID = """
            {"overallSummary":"Adds validation to order placement.","riskScore":"MEDIUM",
             "impactedComponents":["OrderService","Controller"],
             "comments":[{"filePath":"src/A.java","lineNumber":12,"severity":"WARNING","category":"EDGE_CASE",
                          "issueDescription":"Quantity 0 is accepted.","suggestedFix":"Reject qty <= 0."}]}""";
    private static final String INVALID = """
            {"overallSummary":"","riskScore":"LOW","impactedComponents":[],"comments":[]}""";

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final List<Duration> sleeps = new ArrayList<>();
    private ChatModel chatModel;
    private ReviewGenerator generator;
    private final ReviewPrompt prompt = new ReviewPrompt("system", "user", 100, 0);

    @BeforeEach
    void setUp() {
        chatModel = mock(ChatModel.class);
        ReviewProperties properties = new ReviewProperties("gemini-3.5-flash-lite", 12000, 6000, 3, 2,
                Duration.ofSeconds(5), 25, false, true);
        generator = new ReviewGenerator(ChatClient.create(chatModel), validator, properties, sleeps::add);
    }

    private static ChatResponse answer(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void returnsValidatedStructuredResult() {
        when(chatModel.call(any(Prompt.class))).thenReturn(answer(VALID));

        ReviewGenerator.ReviewGeneration generation = generator.generate(prompt);

        assertThat(generation.attempts()).isEqualTo(1);
        assertThat(generation.model()).isEqualTo("gemini-3.5-flash-lite");
        assertThat(generation.result().riskScore()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(generation.result().comments()).singleElement()
                .satisfies(c -> {
                    assertThat(c.lineNumber()).isEqualTo(12);
                    assertThat(c.category()).isEqualTo(Category.EDGE_CASE);
                });
    }

    @Test
    void retriesUnparseableAndInvalidAnswers() {
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(answer("Sorry, here is my review: not json"))
                .thenReturn(answer(INVALID))
                .thenReturn(answer("```json\n" + VALID + "\n```"));

        ReviewGenerator.ReviewGeneration generation = generator.generate(prompt);

        assertThat(generation.attempts()).isEqualTo(3);
        assertThat(generation.result().overallSummary()).startsWith("Adds validation");
    }

    @Test
    void givesUpAfterMaxAttempts() {
        when(chatModel.call(any(Prompt.class))).thenReturn(answer(INVALID));

        assertThatThrownBy(() -> generator.generate(prompt))
                .isInstanceOf(ReviewGenerationException.class)
                .hasMessageContaining("overallSummary");
        verify(chatModel, times(3)).call(any(Prompt.class));
    }

    @Test
    void backsOffOnRateLimitsWithoutSpendingAnswerAttempts() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "per-minute quota"))
                .thenThrow(new ApiException(503, "UNAVAILABLE", "overloaded"))
                .thenReturn(answer(VALID));

        ReviewGenerator.ReviewGeneration generation = generator.generate(prompt);

        assertThat(sleeps).containsExactly(Duration.ofSeconds(5), Duration.ofSeconds(10));
        assertThat(generation.attempts()).isEqualTo(3);
    }

    @Test
    void failsFastOnRetiredModel() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("Failed to generate content",
                        new ApiException(404, "NOT_FOUND", "models/old-model is no longer available")));

        assertThatThrownBy(() -> generator.generate(prompt))
                .isInstanceOf(ReviewGenerationException.class)
                .hasMessageContaining("GEMINI_CHAT_MODEL")
                .hasMessageContaining("no longer available");
        verify(chatModel, times(1)).call(any(Prompt.class));
    }

    @Test
    void failsFastOnDailyQuota() {
        when(chatModel.call(any(Prompt.class)))
                .thenThrow(new ApiException(429, "RESOURCE_EXHAUSTED", "GenerateRequestsPerDayPerProjectPerModel-FreeTier"));

        assertThatThrownBy(() -> generator.generate(prompt)).isInstanceOf(ReviewGenerationException.class);
        assertThat(sleeps).isEmpty();
    }
}
