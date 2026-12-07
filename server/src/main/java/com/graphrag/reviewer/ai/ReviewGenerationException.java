package com.graphrag.reviewer.ai;

/** The model did not produce a valid review within the allowed attempts. */
public class ReviewGenerationException extends RuntimeException {

    private final int attempts;

    public ReviewGenerationException(String message, int attempts, Throwable cause) {
        super(message, cause);
        this.attempts = attempts;
    }

    public int attempts() {
        return attempts;
    }
}
