package com.graphrag.reviewer.exception;

/** A webhook request whose {@code X-Hub-Signature-256} is missing or does not match the payload. */
public class WebhookSignatureException extends RuntimeException {

    public WebhookSignatureException(String message) {
        super(message);
    }
}
