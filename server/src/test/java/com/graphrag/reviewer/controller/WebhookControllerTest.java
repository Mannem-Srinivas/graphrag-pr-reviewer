package com.graphrag.reviewer.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.graphrag.reviewer.config.GitHubProperties;
import com.graphrag.reviewer.exception.ServiceBusyException;
import com.graphrag.reviewer.github.WebhookSignatureVerifier;
import com.graphrag.reviewer.service.WebhookService;
import com.graphrag.reviewer.service.WebhookService.Outcome;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(WebhookController.class)
@Import(WebhookControllerTest.Config.class)
class WebhookControllerTest {

    private static final String SECRET = "test-webhook-secret";
    private static final byte[] PAYLOAD = """
            {"action":"opened","number":7,"pull_request":{"number":7,"title":"t","head":{"sha":"abc"}},
             "repository":{"full_name":"acme/shop"}}""".getBytes(StandardCharsets.UTF_8);

    @TestConfiguration
    static class Config {
        @Bean
        WebhookSignatureVerifier webhookSignatureVerifier() {
            return new WebhookSignatureVerifier(new GitHubProperties("https://api.github.com", null, SECRET,
                    Duration.ofSeconds(1), Duration.ofSeconds(1), 0, Duration.ofSeconds(1)));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WebhookService webhookService;

    private static MockHttpServletRequestBuilder delivery(String event, byte[] body, String signature) {
        MockHttpServletRequestBuilder request = post("/api/webhooks/github")
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-GitHub-Event", event)
                .header("X-GitHub-Delivery", "d-1")
                .content(body);
        return signature == null ? request : request.header("X-Hub-Signature-256", signature);
    }

    @Test
    void missingSignatureIs401() throws Exception {
        mockMvc.perform(delivery("pull_request", PAYLOAD, null))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid or missing webhook signature."));
        verifyNoInteractions(webhookService);
    }

    @Test
    void invalidSignatureIs401() throws Exception {
        mockMvc.perform(delivery("pull_request", PAYLOAD, WebhookSignatureVerifier.sign("wrong-secret", PAYLOAD)))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(webhookService);
    }

    @Test
    void validPullRequestIsAccepted() throws Exception {
        UUID reviewId = UUID.randomUUID();
        given(webhookService.handle(eq("pull_request"), eq("d-1"), any()))
                .willReturn(new WebhookService.Result(Outcome.ACCEPTED, reviewId));

        mockMvc.perform(delivery("pull_request", PAYLOAD, WebhookSignatureVerifier.sign(SECRET, PAYLOAD)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("accepted"))
                .andExpect(jsonPath("$.reviewId").value(reviewId.toString()));
    }

    @Test
    void pingDuplicateAndIgnoredOutcomes() throws Exception {
        byte[] ping = "{\"zen\":\"hi\"}".getBytes(StandardCharsets.UTF_8);
        given(webhookService.handle(eq("ping"), any(), any())).willReturn(new WebhookService.Result(Outcome.PONG, null));
        given(webhookService.handle(eq("pull_request"), any(), any()))
                .willReturn(new WebhookService.Result(Outcome.DUPLICATE, null));
        given(webhookService.handle(eq("issues"), any(), any())).willReturn(new WebhookService.Result(Outcome.IGNORED, null));

        mockMvc.perform(delivery("ping", ping, WebhookSignatureVerifier.sign(SECRET, ping))).andExpect(status().isOk());
        mockMvc.perform(delivery("pull_request", PAYLOAD, WebhookSignatureVerifier.sign(SECRET, PAYLOAD)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("duplicate"));
        mockMvc.perform(delivery("issues", PAYLOAD, WebhookSignatureVerifier.sign(SECRET, PAYLOAD)))
                .andExpect(status().isNoContent());
    }

    @Test
    void fullQueueIs503WithRetryAfter() throws Exception {
        given(webhookService.handle(any(), any(), any())).willThrow(new ServiceBusyException("Review queue is full"));

        mockMvc.perform(delivery("pull_request", PAYLOAD, WebhookSignatureVerifier.sign(SECRET, PAYLOAD)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"));
    }

    @Test
    void formEncodedDeliveriesAreUnsupported() throws Exception {
        mockMvc.perform(post("/api/webhooks/github").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .content("payload=%7B%7D").header("X-Hub-Signature-256", "sha256=00"))
                .andExpect(status().isUnsupportedMediaType());
    }
}
