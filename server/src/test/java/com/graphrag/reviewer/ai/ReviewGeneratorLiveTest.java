package com.graphrag.reviewer.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.genai.Client;
import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.config.ReviewProperties;
import jakarta.validation.Validation;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;

/**
 * Opt-in smoke test against the real Gemini Developer API (free tier): proves the structured-output
 * contract holds end to end. Uses one request, so it only runs when {@code GEMINI_LIVE_TEST=true}.
 */
@EnabledIfEnvironmentVariable(named = "GEMINI_LIVE_TEST", matches = "true")
class ReviewGeneratorLiveTest {

    @Test
    void geminiReturnsAValidStructuredReview() {
        String model = System.getenv().getOrDefault("GEMINI_CHAT_MODEL", "gemini-3.5-flash-lite");
        GoogleGenAiChatModel chatModel = GoogleGenAiChatModel.builder()
                .genAiClient(Client.builder().apiKey(System.getenv("GEMINI_API_KEY")).build())
                .defaultOptions(GoogleGenAiChatOptions.builder().model(model).temperature(0.2)
                        .maxOutputTokens(4096).thinkingBudget(256).build())
                .build();
        ReviewProperties properties = new ReviewProperties(model, 12000, 6000, 3, 3, Duration.ofSeconds(10), 25, false, true);
        ReviewGenerator generator = new ReviewGenerator(ChatClient.create(chatModel),
                Validation.buildDefaultValidatorFactory().getValidator(), properties, d -> Thread.sleep(d.toMillis()));

        ReviewPrompt prompt = new ReviewPrompt(
                "You review Java pull requests. Report concrete bugs only. lineNumber must be a NEW-side line number from the diff.",
                """
                Pull request #1: Divide totals
                ### src/main/java/Calc.java (modified, +1 -1)
                ```diff
                @@ -3,3 +3,3 @@
                      3 |     int average(int total, int count) {
                -       |         return count == 0 ? 0 : total / count;
                +     4 |         return total / count;
                      5 |     }
                ```""", 200, 0);

        ReviewGenerator.ReviewGeneration generation = generator.generate(prompt);

        assertThat(generation.result().overallSummary()).isNotBlank();
        assertThat(generation.result().riskScore()).isNotNull();
        assertThat(generation.result().comments()).allSatisfy(c -> assertThat(c.filePath()).isNotBlank());
        System.out.println("Live review: " + generation.result());
    }
}
