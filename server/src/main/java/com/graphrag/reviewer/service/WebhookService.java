package com.graphrag.reviewer.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.github.WebhookEvents.PullRequestEvent;
import com.graphrag.reviewer.persistence.TriggerSource;
import com.graphrag.reviewer.service.WebhookDeliveryService.Registration;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Routes a verified GitHub webhook delivery. Signature checking happens before this class is called.
 *
 * <ul>
 *   <li>{@code ping} → acknowledged, nothing stored.</li>
 *   <li>{@code pull_request} with action {@code opened}, {@code synchronize} or {@code reopened} → a review
 *       is queued (202).</li>
 *   <li>Anything else → logged as {@code IGNORED} (204), so the delivery log shows why nothing happened.</li>
 *   <li>A delivery id seen before → 202 without reprocessing, unless the earlier attempt failed.</li>
 * </ul>
 */
@Service
public class WebhookService {

    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);
    static final Set<String> REVIEW_ACTIONS = Set.of("opened", "synchronize", "reopened");

    public enum Outcome { PONG, ACCEPTED, DUPLICATE, IGNORED }

    public record Result(Outcome outcome, UUID reviewId) {
    }

    private final ObjectMapper objectMapper;
    private final WebhookDeliveryService deliveries;
    private final ReviewSubmitter submitter;
    private final ReviewProperties properties;

    public WebhookService(ObjectMapper objectMapper, WebhookDeliveryService deliveries, ReviewSubmitter submitter,
                          ReviewProperties properties) {
        this.objectMapper = objectMapper;
        this.deliveries = deliveries;
        this.submitter = submitter;
        this.properties = properties;
    }

    public Result handle(String event, String deliveryId, byte[] payload) {
        if ("ping".equals(event)) {
            log.info("Webhook ping received");
            return new Result(Outcome.PONG, null);
        }
        if (deliveryId == null || deliveryId.isBlank() || deliveryId.length() > 100) {
            throw new IllegalArgumentException("Missing or invalid X-GitHub-Delivery header");
        }
        if (event == null || event.isBlank()) {
            throw new IllegalArgumentException("Missing X-GitHub-Event header");
        }
        if (!"pull_request".equals(event)) {
            return ignore(deliveryId, event, null, null, null, "event type");
        }

        PullRequestEvent pr = parse(payload);
        String fullName = pr.repository() == null ? null : pr.repository().fullName();
        if (fullName == null || pr.number() <= 0) {
            throw new IllegalArgumentException("pull_request payload without repository or number");
        }
        if (!REVIEW_ACTIONS.contains(pr.action())) {
            return ignore(deliveryId, event, pr.action(), fullName, pr.number(), "action");
        }

        Registration registration;
        try {
            registration = deliveries.registerForProcessing(deliveryId, event, pr.action(), fullName, pr.number());
        } catch (DataIntegrityViolationException e) {
            registration = Registration.DUPLICATE;
        }
        if (registration == Registration.DUPLICATE) {
            log.info("Duplicate delivery {} for {}#{}; not reprocessing", deliveryId, fullName, pr.number());
            return new Result(Outcome.DUPLICATE, null);
        }

        GitHubRepoRef repo = GitHubRepoRef.parse(fullName);
        String title = pr.pullRequest() == null ? null : pr.pullRequest().title();
        String headSha = pr.pullRequest() == null || pr.pullRequest().head() == null ? null : pr.pullRequest().head().sha();
        UUID reviewId = submitter.submit(repo, pr.number(), title, headSha, deliveryId, TriggerSource.WEBHOOK,
                properties.publishEnabled());
        log.info("Accepted {} delivery {} ({}) for {}#{}", registration == Registration.RETRY ? "redelivered" : "new",
                deliveryId, pr.action(), fullName, pr.number());
        return new Result(Outcome.ACCEPTED, reviewId);
    }

    private Result ignore(String deliveryId, String event, String action, String repo, Integer number, String reason) {
        try {
            deliveries.recordIgnored(deliveryId, event, action, repo, number);
        } catch (DataIntegrityViolationException e) {
            // Concurrent duplicate of an ignored delivery: nothing to do either way.
        }
        log.info("Ignoring delivery {}: unsupported {} ({}{})", deliveryId, reason, event, action == null ? "" : "/" + action);
        return new Result(Outcome.IGNORED, null);
    }

    private PullRequestEvent parse(byte[] payload) {
        try {
            return objectMapper.readValue(payload, PullRequestEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Malformed pull_request payload");
        } catch (IOException e) {
            throw new IllegalArgumentException("Unreadable pull_request payload");
        }
    }
}
