package com.graphrag.reviewer.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Codebase chat tuning.
 *
 * @param topK                    code chunks retrieved by vector search per question
 * @param maxGraphRows            cap on callers/callees added around the retrieved methods
 * @param maxContextTokens        approximate budget for the retrieved-code block in the prompt
 * @param memoryMessages          messages kept per conversation window (user + assistant)
 * @param maxQuestionChars        longest accepted question
 * @param maxRateLimitRetries     retries on Gemini 429/503 before the first token is streamed
 * @param rateLimitInitialBackoff first wait after a rate-limit error; doubles each time
 */
@Validated
@ConfigurationProperties("app.chat")
public record ChatProperties(
        @Min(1) @Max(20) int topK,
        @Min(0) @Max(500) int maxGraphRows,
        @Min(500) @Max(100_000) int maxContextTokens,
        @Min(2) @Max(100) int memoryMessages,
        @Min(10) @Max(20_000) int maxQuestionChars,
        @Min(0) @Max(5) int maxRateLimitRetries,
        @NotNull Duration rateLimitInitialBackoff) {
}
