package com.graphrag.reviewer.github;

import com.graphrag.reviewer.config.GitHubProperties;
import com.graphrag.reviewer.github.GitHubModels.CreateReview;
import com.graphrag.reviewer.github.GitHubModels.CreatedReview;
import com.graphrag.reviewer.github.GitHubModels.PullRequest;
import com.graphrag.reviewer.github.GitHubModels.PullRequestFile;
import com.graphrag.reviewer.github.GitHubModels.Repository;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Thin, typed wrapper around the GitHub REST endpoints this application needs.
 *
 * <p><b>Rate limits.</b> GitHub signals limits with 403 or 429 plus either {@code Retry-After}
 * (secondary limits) or {@code X-RateLimit-Remaining: 0} with an epoch {@code X-RateLimit-Reset}
 * (primary limit). Every call goes through {@link #withRateLimitHandling}: it waits and retries when the
 * reset is near, and otherwise fails fast with a {@link GitHubRateLimitException} that says when to retry.
 * Blocking a worker thread for up to an hour would starve the bounded executors, so the longest wait is
 * capped by configuration. A plain 403 (missing permission) is not retried.
 *
 * <p><b>Repository download</b> uses the zipball endpoint: one request for the whole tree instead of one
 * request per file, which matters under a 60-or-5000-requests-per-hour budget. The archive is streamed
 * to disk with a hard size cap, never buffered in memory.
 */
@Component
public class GitHubClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubClient.class);
    private static final int PAGE_SIZE = 100;
    /** GitHub returns at most 3000 files for a pull request. */
    private static final int MAX_PR_FILE_PAGES = 30;

    /** Waiting is abstracted so tests do not sleep. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final RestClient restClient;
    private final GitHubProperties properties;
    private final Sleeper sleeper;
    private final Clock clock;

    @Autowired
    public GitHubClient(RestClient gitHubRestClient, GitHubProperties properties) {
        this(gitHubRestClient, properties, duration -> Thread.sleep(duration.toMillis()), Clock.systemUTC());
    }

    GitHubClient(RestClient restClient, GitHubProperties properties, Sleeper sleeper, Clock clock) {
        this.restClient = restClient;
        this.properties = properties;
        this.sleeper = sleeper;
        this.clock = clock;
    }

    public Repository getRepository(GitHubRepoRef repo) {
        return withRateLimitHandling("get repository " + repo.fullName(), () -> restClient.get()
                .uri("/repos/{owner}/{repo}", repo.owner(), repo.name())
                .retrieve()
                .body(Repository.class));
    }

    /** Resolves a branch, tag or SHA to the full commit SHA, so a job indexes one exact snapshot. */
    public String resolveCommitSha(GitHubRepoRef repo, String ref) {
        String sha = withRateLimitHandling("resolve " + ref, () -> restClient.get()
                .uri("/repos/{owner}/{repo}/commits/{ref}", repo.owner(), repo.name(), ref)
                .header(HttpHeaders.ACCEPT, "application/vnd.github.sha")
                .retrieve()
                .body(String.class));
        if (sha == null || !sha.trim().matches("[0-9a-f]{40}")) {
            throw new GitHubApiException(502, "GitHub returned an unexpected commit SHA for ref " + ref);
        }
        return sha.trim();
    }

    /**
     * Streams the repository archive at {@code commitSha} to {@code target}.
     *
     * @throws ArchiveTooLargeException when the archive exceeds {@code maxBytes}
     */
    public void downloadZipball(GitHubRepoRef repo, String commitSha, Path target, long maxBytes) {
        withRateLimitHandling("download " + repo.fullName(), () -> restClient.get()
                .uri("/repos/{owner}/{repo}/zipball/{ref}", repo.owner(), repo.name(), commitSha)
                .exchange((request, response) -> {
                    if (response.getStatusCode().isError()) {
                        throw new RestClientResponseException("Zipball download failed",
                                response.getStatusCode(), response.getStatusText(), response.getHeaders(),
                                response.getBody().readNBytes(4096), null);
                    }
                    try (InputStream in = response.getBody(); OutputStream out = Files.newOutputStream(target)) {
                        copyWithLimit(in, out, maxBytes);
                    }
                    return null;
                }, true));
    }

    public PullRequest getPullRequest(GitHubRepoRef repo, int number) {
        return withRateLimitHandling("get PR #" + number, () -> restClient.get()
                .uri("/repos/{owner}/{repo}/pulls/{number}", repo.owner(), repo.name(), number)
                .retrieve()
                .body(PullRequest.class));
    }

    /** All changed files of a pull request (paginated, up to GitHub's 3000-file maximum). */
    public List<PullRequestFile> listPullRequestFiles(GitHubRepoRef repo, int number) {
        List<PullRequestFile> files = new ArrayList<>();
        for (int page = 1; page <= MAX_PR_FILE_PAGES; page++) {
            int currentPage = page;
            List<PullRequestFile> batch = withRateLimitHandling("list PR #" + number + " files", () -> restClient.get()
                    .uri("/repos/{owner}/{repo}/pulls/{number}/files?per_page={size}&page={page}",
                            repo.owner(), repo.name(), number, PAGE_SIZE, currentPage)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<PullRequestFile>>() { }));
            if (batch == null || batch.isEmpty()) {
                break;
            }
            files.addAll(batch);
            if (batch.size() < PAGE_SIZE) {
                break;
            }
        }
        return files;
    }

    /** Posts one review. Callers only ever send {@code event=COMMENT}; this client never approves or blocks a PR. */
    public CreatedReview createReview(GitHubRepoRef repo, int number, CreateReview review) {
        if (!"COMMENT".equals(review.event())) {
            throw new IllegalArgumentException("Only COMMENT reviews are allowed");
        }
        return withRateLimitHandling("post review on PR #" + number, () -> restClient.post()
                .uri("/repos/{owner}/{repo}/pulls/{number}/reviews", repo.owner(), repo.name(), number)
                .body(review)
                .retrieve()
                .body(CreatedReview.class));
    }

    <T> T withRateLimitHandling(String operation, Supplier<T> call) {
        for (int attempt = 0; ; attempt++) {
            try {
                return call.get();
            } catch (RestClientResponseException e) {
                Duration wait = rateLimitWait(e.getStatusCode(), e.getResponseHeaders());
                if (wait == null) {
                    throw new GitHubApiException(e.getStatusCode().value(),
                            "GitHub " + operation + " failed with HTTP " + e.getStatusCode().value(), e);
                }
                if (attempt >= properties.maxRateLimitRetries() || wait.compareTo(properties.maxRateLimitWait()) > 0) {
                    throw new GitHubRateLimitException(wait);
                }
                log.warn("GitHub rate limit hit during {}; waiting {}s (attempt {})", operation, wait.toSeconds(), attempt + 1);
                sleep(wait);
            } catch (ResourceAccessException e) {
                throw new GitHubApiException(503, "Could not reach GitHub during " + operation, e);
            }
        }
    }

    /** Returns how long to wait before retrying, or {@code null} when the error is not a rate limit. */
    Duration rateLimitWait(HttpStatusCode status, HttpHeaders headers) {
        if (headers == null || (status.value() != 403 && status.value() != 429)) {
            return null;
        }
        String retryAfter = headers.getFirst("Retry-After");
        if (retryAfter != null && retryAfter.trim().matches("\\d+")) {
            return Duration.ofSeconds(Long.parseLong(retryAfter.trim()));
        }
        String remaining = headers.getFirst("X-RateLimit-Remaining");
        String reset = headers.getFirst("X-RateLimit-Reset");
        if ("0".equals(remaining) && reset != null && reset.trim().matches("\\d+")) {
            Duration untilReset = Duration.between(clock.instant(), Instant.ofEpochSecond(Long.parseLong(reset.trim())));
            return untilReset.isNegative() ? Duration.ofSeconds(1) : untilReset.plusSeconds(1);
        }
        return status.value() == 429 ? Duration.ofSeconds(60) : null;
    }

    private void sleep(Duration wait) {
        try {
            sleeper.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GitHubApiException(503, "Interrupted while waiting for the GitHub rate limit to reset", e);
        }
    }

    static void copyWithLimit(InputStream in, OutputStream out, long maxBytes) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new ArchiveTooLargeException(
                        "Repository archive exceeds the " + (maxBytes / (1024 * 1024)) + " MB limit");
            }
            out.write(buffer, 0, read);
        }
    }
}
