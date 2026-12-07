package com.graphrag.reviewer.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphrag.reviewer.config.ReviewProperties;
import com.graphrag.reviewer.github.GitHubRepoRef;
import com.graphrag.reviewer.persistence.TriggerSource;
import com.graphrag.reviewer.service.WebhookDeliveryService.Registration;
import com.graphrag.reviewer.service.WebhookService.Outcome;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class WebhookServiceTest {

    private final WebhookDeliveryService deliveries = mock(WebhookDeliveryService.class);
    private final ReviewSubmitter submitter = mock(ReviewSubmitter.class);
    private final WebhookService service = new WebhookService(new ObjectMapper(), deliveries, submitter,
            new ReviewProperties("m", 12000, 6000, 3, 3, Duration.ofSeconds(1), 25, true, false));

    private static byte[] pullRequest(String action) {
        return ("""
                {"action":"%s","number":7,"pull_request":{"number":7,"title":"Add search","draft":false,
                 "head":{"ref":"feature","sha":"abc123"},"base":{"ref":"main","sha":"def"}},
                 "repository":{"full_name":"Acme/Shop","private":false},"sender":{"login":"dev"}}"""
                .formatted(action)).getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void queuesReviewForSupportedActions() {
        UUID reviewId = UUID.randomUUID();
        when(deliveries.registerForProcessing("d-1", "pull_request", "synchronize", "Acme/Shop", 7)).thenReturn(Registration.NEW);
        when(submitter.submit(any(), eq(7), eq("Add search"), eq("abc123"), eq("d-1"), eq(TriggerSource.WEBHOOK), eq(true)))
                .thenReturn(reviewId);

        WebhookService.Result result = service.handle("pull_request", "d-1", pullRequest("synchronize"));

        assertThat(result.outcome()).isEqualTo(Outcome.ACCEPTED);
        assertThat(result.reviewId()).isEqualTo(reviewId);
        verify(submitter).submit(eq(GitHubRepoRef.parse("Acme/Shop")), eq(7), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void duplicateDeliveryIsNotReprocessed() {
        when(deliveries.registerForProcessing(any(), any(), any(), any(), any())).thenReturn(Registration.DUPLICATE);

        assertThat(service.handle("pull_request", "d-1", pullRequest("opened")).outcome()).isEqualTo(Outcome.DUPLICATE);
        verify(submitter, never()).submit(any(), anyInt(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void concurrentFirstDeliveryLosingTheInsertRaceIsADuplicate() {
        when(deliveries.registerForProcessing(any(), any(), any(), any(), any()))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThat(service.handle("pull_request", "d-1", pullRequest("opened")).outcome()).isEqualTo(Outcome.DUPLICATE);
    }

    @Test
    void failedDeliveryCanBeRedelivered() {
        when(deliveries.registerForProcessing(any(), any(), any(), any(), any())).thenReturn(Registration.RETRY);
        when(submitter.submit(any(), anyInt(), any(), any(), any(), any(), anyBoolean())).thenReturn(UUID.randomUUID());

        assertThat(service.handle("pull_request", "d-1", pullRequest("reopened")).outcome()).isEqualTo(Outcome.ACCEPTED);
    }

    @Test
    void ignoresOtherActionsAndEvents() {
        assertThat(service.handle("pull_request", "d-2", pullRequest("closed")).outcome()).isEqualTo(Outcome.IGNORED);
        assertThat(service.handle("push", "d-3", "{}".getBytes(StandardCharsets.UTF_8)).outcome()).isEqualTo(Outcome.IGNORED);
        verify(deliveries).recordIgnored("d-2", "pull_request", "closed", "Acme/Shop", 7);
        verify(deliveries).recordIgnored("d-3", "push", null, null, null);
        verify(submitter, never()).submit(any(), anyInt(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void pingNeedsNoDeliveryBookkeeping() {
        assertThat(service.handle("ping", null, "{}".getBytes(StandardCharsets.UTF_8)).outcome()).isEqualTo(Outcome.PONG);
        verify(deliveries, never()).recordIgnored(anyString(), any(), any(), any(), any());
    }

    @Test
    void rejectsMalformedRequests() {
        assertThatThrownBy(() -> service.handle("pull_request", null, pullRequest("opened")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.handle("pull_request", "d-1", "not json".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.handle("pull_request", "d-1", "{\"action\":\"opened\"}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
