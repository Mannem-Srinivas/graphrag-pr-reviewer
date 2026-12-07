package com.graphrag.reviewer.exception;

import com.graphrag.reviewer.ai.ReviewGenerationException;
import com.graphrag.reviewer.config.CorrelationIdFilter;
import com.graphrag.reviewer.github.GitHubApiException;
import com.graphrag.reviewer.github.GitHubRateLimitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Translates exceptions into RFC 7807 {@link ProblemDetail} responses.
 *
 * <p>Extending {@link ResponseEntityExceptionHandler} gives standard Spring MVC errors (validation,
 * bad JSON, unsupported media type) a consistent problem body for free. Domain exceptions map to
 * specific statuses with their own message. Unexpected exceptions are logged with their stack trace but
 * answered with a generic message: internal details such as Cypher, SQL or upstream API errors must not
 * leak to callers. Every problem carries the request's correlation id so a user-visible error can be
 * matched to its log lines.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    public ProblemDetail handleNotFound(ResourceNotFoundException ex) {
        return problem(HttpStatus.NOT_FOUND, "Not Found", ex.getMessage());
    }

    /** Deliberately terse: an attacker probing the endpoint learns nothing about why the signature failed. */
    @ExceptionHandler(WebhookSignatureException.class)
    public ProblemDetail handleSignature(WebhookSignatureException ex) {
        log.warn("Rejected webhook: {}", ex.getMessage());
        return problem(HttpStatus.UNAUTHORIZED, "Unauthorized", "Invalid or missing webhook signature.");
    }

    @ExceptionHandler(ConflictException.class)
    public ProblemDetail handleConflict(ConflictException ex) {
        return problem(HttpStatus.CONFLICT, "Conflict", ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleBadRequest(IllegalArgumentException ex) {
        return problem(HttpStatus.BAD_REQUEST, "Bad Request", ex.getMessage());
    }

    @ExceptionHandler(ServiceBusyException.class)
    public ResponseEntity<ProblemDetail> handleBusy(ServiceBusyException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "30")
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "Service Busy", ex.getMessage()));
    }

    @ExceptionHandler(GitHubRateLimitException.class)
    public ResponseEntity<ProblemDetail> handleRateLimit(GitHubRateLimitException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, ex.retryAfter().toSeconds())))
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "GitHub Rate Limit", ex.getMessage()));
    }

    @ExceptionHandler(GitHubApiException.class)
    public ProblemDetail handleGitHub(GitHubApiException ex) {
        log.warn("GitHub API error: {}", ex.getMessage());
        HttpStatus status = ex.status() == 404 ? HttpStatus.NOT_FOUND : HttpStatus.BAD_GATEWAY;
        String detail = ex.status() == 404
                ? "Not found on GitHub (check the repository name, and that GITHUB_TOKEN can read it)"
                : ex.getMessage();
        return problem(status, "GitHub Error", detail);
    }

    @ExceptionHandler(ReviewGenerationException.class)
    public ProblemDetail handleReviewGeneration(ReviewGenerationException ex) {
        log.warn("Review generation failed after {} attempts: {}", ex.attempts(), ex.getMessage());
        return problem(HttpStatus.BAD_GATEWAY, "Review Generation Failed", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal Server Error", "An unexpected error occurred.");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId != null) {
            problem.setProperty("correlationId", correlationId);
        }
        return problem;
    }
}
