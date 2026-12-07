package com.graphrag.reviewer.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * GitHub access, bound from {@code app.github.*}. The token and webhook secret come only from the
 * environment ({@code GITHUB_TOKEN}, {@code GITHUB_WEBHOOK_SECRET}); they are never accepted in a request.
 *
 * @param token             optional for public repositories (60 requests/hour unauthenticated); required to post reviews
 * @param maxRateLimitRetries how often a rate-limited call is retried after waiting
 * @param maxRateLimitWait  longest single wait; a longer reset time fails fast with a clear error instead of blocking a worker
 */
@Validated
@ConfigurationProperties("app.github")
public record GitHubProperties(
        @NotBlank String apiUrl,
        String token,
        String webhookSecret,
        @NotNull Duration connectTimeout,
        @NotNull Duration readTimeout,
        @Min(0) int maxRateLimitRetries,
        @NotNull Duration maxRateLimitWait) {

    public boolean hasToken() {
        return token != null && !token.isBlank();
    }

    public boolean hasWebhookSecret() {
        return webhookSecret != null && !webhookSecret.isBlank();
    }
}
