package com.graphrag.reviewer.github;

import static org.assertj.core.api.Assertions.assertThat;

import com.graphrag.reviewer.config.GitHubProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class WebhookSignatureVerifierTest {

    private static final byte[] BODY = "{\"zen\":\"Keep it logically awesome.\"}".getBytes(StandardCharsets.UTF_8);

    private static WebhookSignatureVerifier verifier(String secret) {
        return new WebhookSignatureVerifier(new GitHubProperties("https://api.github.com", null, secret,
                Duration.ofSeconds(1), Duration.ofSeconds(1), 0, Duration.ofSeconds(1)));
    }

    @Test
    void acceptsValidSignature() {
        assertThat(verifier("s3cret").isValid(BODY, WebhookSignatureVerifier.sign("s3cret", BODY))).isTrue();
    }

    @Test
    void matchesGitHubDocumentedExample() {
        // https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries#testing-the-webhook-payload-validation
        byte[] body = "Hello, World!".getBytes(StandardCharsets.UTF_8);
        assertThat(verifier("It's a Secret to Everybody").isValid(body,
                "sha256=757107ea0eb2509fc211221cce984b8a37570b6d7586c22c46f4379c8b043e17")).isTrue();
    }

    @Test
    void rejectsInvalidSignatures() {
        WebhookSignatureVerifier verifier = verifier("s3cret");
        String valid = WebhookSignatureVerifier.sign("s3cret", BODY);

        assertThat(verifier.isValid(BODY, WebhookSignatureVerifier.sign("other", BODY))).isFalse();
        assertThat(verifier.isValid("{\"zen\":\"tampered\"}".getBytes(StandardCharsets.UTF_8), valid)).isFalse();
        assertThat(verifier.isValid(BODY, valid.replace("sha256=", "sha1="))).isFalse();
        assertThat(verifier.isValid(BODY, "sha256=not-hex")).isFalse();
        assertThat(verifier.isValid(BODY, "sha256=")).isFalse();
    }

    @Test
    void rejectsMissingSignatureOrBody() {
        assertThat(verifier("s3cret").isValid(BODY, null)).isFalse();
        assertThat(verifier("s3cret").isValid(null, "sha256=00")).isFalse();
    }

    @Test
    void failsClosedWithoutConfiguredSecret() {
        assertThat(verifier("").isValid(BODY, WebhookSignatureVerifier.sign("x", BODY))).isFalse();
        assertThat(verifier(null).isValid(BODY, WebhookSignatureVerifier.sign("anything", BODY))).isFalse();
    }
}
