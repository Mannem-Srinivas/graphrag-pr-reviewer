package com.graphrag.reviewer.github;

import java.time.Duration;

/** GitHub's rate limit is exhausted and the reset is further away than we are willing to wait. */
public class GitHubRateLimitException extends RuntimeException {

    private final Duration retryAfter;

    public GitHubRateLimitException(Duration retryAfter) {
        super("GitHub API rate limit exceeded; retry in about " + Math.max(1, retryAfter.toSeconds()) + "s"
                + " (set GITHUB_TOKEN to raise the limit from 60 to 5000 requests/hour)");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
