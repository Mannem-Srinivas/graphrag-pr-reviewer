package com.graphrag.reviewer.controller;

import com.graphrag.reviewer.dto.ReviewAcceptedResponse;
import com.graphrag.reviewer.exception.WebhookSignatureException;
import com.graphrag.reviewer.github.WebhookSignatureVerifier;
import com.graphrag.reviewer.service.WebhookService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * GitHub webhook receiver.
 *
 * <p>The body is bound as {@code byte[]} so the HMAC is computed over exactly the bytes GitHub signed;
 * JSON is parsed only after the signature checks out. Only {@code application/json} deliveries are
 * accepted: for form-encoded deliveries the servlet container re-encodes the body from parsed
 * parameters, which breaks the signature. The response is sent before any GitHub or Gemini work starts,
 * well inside GitHub's 10-second delivery timeout.
 */
@RestController
public class WebhookController {

    private final WebhookSignatureVerifier verifier;
    private final WebhookService webhooks;

    public WebhookController(WebhookSignatureVerifier verifier, WebhookService webhooks) {
        this.verifier = verifier;
        this.webhooks = webhooks;
    }

    @PostMapping(path = "/api/webhooks/github", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ReviewAcceptedResponse> receive(
            @RequestHeader(name = "X-GitHub-Event", required = false) String event,
            @RequestHeader(name = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) String signature,
            @RequestBody(required = false) byte[] body) {
        if (!verifier.isValid(body, signature)) {
            throw new WebhookSignatureException(signature == null ? "missing signature" : "signature mismatch");
        }
        WebhookService.Result result = webhooks.handle(event, deliveryId, body);
        return switch (result.outcome()) {
            case PONG -> ResponseEntity.ok(new ReviewAcceptedResponse("pong", null));
            case ACCEPTED -> ResponseEntity.accepted().body(new ReviewAcceptedResponse("accepted", result.reviewId()));
            case DUPLICATE -> ResponseEntity.accepted().body(new ReviewAcceptedResponse("duplicate", null));
            case IGNORED -> ResponseEntity.noContent().build();
        };
    }
}
