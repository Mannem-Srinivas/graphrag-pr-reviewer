package com.graphrag.reviewer.ai;

import com.graphrag.reviewer.ai.ReviewPromptBuilder.ReviewPrompt;
import com.graphrag.reviewer.config.ReviewProperties;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Duration;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Calls Gemini for a structured {@link PullRequestReviewResult}.
 *
 * <p>Two independent retry budgets:
 * <ul>
 *   <li><b>Bad answers</b> — unparseable JSON or a result failing Bean Validation — are retried up to
 *       {@code maxLlmAttempts} in total; LLM output is probabilistic, so a second sample usually works.</li>
 *   <li><b>Rate limits</b> (429/503) are retried with exponential backoff up to {@code maxRateLimitRetries}.
 *       They do not consume answer attempts, because nothing was wrong with the prompt. A daily-quota error
 *       fails immediately: waiting seconds cannot fix it.</li>
 * </ul>
 * Other 4xx errors (unknown or retired model, bad key) fail on the first attempt.
 * JSON output is requested natively ({@code responseMimeType=application/json}) and Spring AI appends the
 * record's JSON schema to the prompt; messages are passed as objects, so diff text containing braces is
 * never treated as a template.
 */
@Component
public class ReviewGenerator {

    private static final Logger log = LoggerFactory.getLogger(ReviewGenerator.class);

    /** Result plus the bookkeeping stored with each review. */
    public record ReviewGeneration(PullRequestReviewResult result, String model, int attempts, long llmMillis) {
    }

    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final ChatClient chatClient;
    private final Validator validator;
    private final ReviewProperties properties;
    private final Sleeper sleeper;

    @Autowired
    public ReviewGenerator(ChatClient.Builder chatClientBuilder, Validator validator, ReviewProperties properties) {
        this(chatClientBuilder.build(), validator, properties, d -> Thread.sleep(d.toMillis()));
    }

    ReviewGenerator(ChatClient chatClient, Validator validator, ReviewProperties properties, Sleeper sleeper) {
        this.chatClient = chatClient;
        this.validator = validator;
        this.properties = properties;
        this.sleeper = sleeper;
    }

    public ReviewGeneration generate(ReviewPrompt prompt) {
        long started = System.nanoTime();
        int answerAttempts = 0;
        int rateLimitRetries = 0;
        Duration backoff = properties.rateLimitInitialBackoff();
        RuntimeException lastError = null;
        while (answerAttempts < properties.maxLlmAttempts()) {
            try {
                ResponseEntity<ChatResponse, PullRequestReviewResult> response = chatClient.prompt()
                        .messages(new SystemMessage(prompt.system()), new UserMessage(prompt.user()))
                        .options(GoogleGenAiChatOptions.builder().responseMimeType("application/json").build())
                        .call()
                        .responseEntity(PullRequestReviewResult.class);
                answerAttempts++;
                PullRequestReviewResult result = response.entity();
                validate(result);
                String model = modelOf(response.response());
                return new ReviewGeneration(result, model, answerAttempts + rateLimitRetries, elapsedMillis(started));
            } catch (InvalidReviewException e) {
                lastError = e;
                log.warn("Review attempt {} rejected: {}", answerAttempts, e.getMessage());
            } catch (RuntimeException e) {
                if (AiErrors.isRateLimitOrOverload(e)) {
                    if (AiErrors.isDailyQuotaExhausted(e) || rateLimitRetries >= properties.maxRateLimitRetries()) {
                        throw new ReviewGenerationException("Gemini rate limit or quota exhausted: " + e.getMessage(),
                                answerAttempts + rateLimitRetries, e);
                    }
                    rateLimitRetries++;
                    log.warn("Gemini rate limited; retrying in {}s ({}/{})", backoff.toSeconds(), rateLimitRetries,
                            properties.maxRateLimitRetries());
                    sleep(backoff);
                    backoff = backoff.multipliedBy(2);
                    continue;
                }
                answerAttempts++;
                if (AiErrors.isNonRetryableClientError(e)) {
                    throw new ReviewGenerationException("Gemini rejected the request (check GEMINI_API_KEY and "
                            + "GEMINI_CHAT_MODEL): " + rootMessage(e), answerAttempts + rateLimitRetries, e);
                }
                lastError = e;
                log.warn("Review attempt {} failed: {}", answerAttempts, e.toString());
            }
        }
        throw new ReviewGenerationException("No valid review after " + answerAttempts + " attempts: "
                + (lastError == null ? "unknown error" : lastError.getMessage()), answerAttempts + rateLimitRetries, lastError);
    }

    private void validate(PullRequestReviewResult result) {
        if (result == null) {
            throw new InvalidReviewException("empty response");
        }
        Set<ConstraintViolation<PullRequestReviewResult>> violations = validator.validate(result);
        if (!violations.isEmpty()) {
            throw new InvalidReviewException(violations.stream()
                    .map(v -> v.getPropertyPath() + " " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining("; ")));
        }
    }

    private String modelOf(ChatResponse response) {
        if (response != null && response.getMetadata() != null && response.getMetadata().getModel() != null
                && !response.getMetadata().getModel().isBlank()) {
            return response.getMetadata().getModel();
        }
        return properties.model();
    }

    private void sleep(Duration duration) {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReviewGenerationException("Interrupted while waiting for Gemini rate limit", 0, e);
        }
    }

    private static String rootMessage(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage();
    }

    private static long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    static final class InvalidReviewException extends RuntimeException {
        InvalidReviewException(String message) {
            super(message);
        }
    }
}
