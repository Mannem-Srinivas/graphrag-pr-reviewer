package com.graphrag.reviewer.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Review engine settings, bound from {@code app.review.*}.
 *
 * @param model                  Gemini model name (from {@code GEMINI_CHAT_MODEL}), recorded with every review
 * @param maxPromptTokens        approximate prompt budget; lower-priority context is dropped first to fit
 * @param maxPatchCharsPerFile   longest diff kept per file before truncation
 * @param maxLlmAttempts         total attempts when the answer cannot be parsed or fails validation
 * @param maxRateLimitRetries    extra attempts after a 429/503 from Gemini
 * @param rateLimitInitialBackoff first wait after a rate-limit error; doubles each time
 * @param maxInlineComments      inline comments posted per review; the rest go into the review body
 * @param publishEnabled         when false, reviews are generated and stored but not posted (dry run)
 * @param internalEndpointsEnabled exposes {@code /api/internal/reviews/**} for manual runs; disable on shared deployments
 */
@Validated
@ConfigurationProperties("app.review")
public record ReviewProperties(
        @NotBlank String model,
        @Min(2000) @Max(200_000) int maxPromptTokens,
        @Min(500) int maxPatchCharsPerFile,
        @Min(1) @Max(5) int maxLlmAttempts,
        @Min(0) @Max(6) int maxRateLimitRetries,
        @NotNull Duration rateLimitInitialBackoff,
        @Min(0) @Max(50) int maxInlineComments,
        boolean publishEnabled,
        boolean internalEndpointsEnabled) {
}
