package com.graphrag.reviewer.ai;

import com.google.genai.errors.ApiException;

/** Classifies errors from the Gemini client. */
public final class AiErrors {

    private AiErrors() {
    }

    /**
     * True for errors worth waiting out: HTTP 429 (free-tier per-minute quota) and 503 (model overloaded).
     * The Gemini SDK's {@link ApiException} may be wrapped by Spring AI, so the whole cause chain is checked.
     */
    public static boolean isRateLimitOrOverload(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ApiException api && (api.code() == 429 || api.code() == 503)) {
                return true;
            }
            String message = t.getMessage();
            if (message != null && (message.contains("RESOURCE_EXHAUSTED") || message.contains("429 ")
                    || message.contains("UNAVAILABLE"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * True for client errors no retry can fix: a wrong or retired model name (404), a bad API key (401/403)
     * or a rejected request (400). Retrying these only burns free-tier quota.
     */
    public static boolean isNonRetryableClientError(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof ApiException api && api.code() >= 400 && api.code() < 500 && api.code() != 429
                    && api.code() != 408) {
                return true;
            }
        }
        return false;
    }

    /** True when the daily free-tier quota is used up, which no amount of waiting within a request fixes. */
    public static boolean isDailyQuotaExhausted(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause() == t ? null : t.getCause()) {
            String message = t.getMessage();
            if (message != null && message.contains("PerDay")) {
                return true;
            }
        }
        return false;
    }
}
