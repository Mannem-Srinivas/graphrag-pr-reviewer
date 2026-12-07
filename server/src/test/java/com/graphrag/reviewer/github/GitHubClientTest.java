package com.graphrag.reviewer.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.graphrag.reviewer.config.GitHubProperties;
import com.graphrag.reviewer.github.GitHubModels.CreateReview;
import com.graphrag.reviewer.github.GitHubModels.ReviewComment;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GitHubClientTest {

    private static final GitHubRepoRef REPO = new GitHubRepoRef("acme", "shop");
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private MockRestServiceServer server;
    private GitHubClient client;
    private final List<Duration> sleeps = new ArrayList<>();

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.test");
        server = MockRestServiceServer.bindTo(builder).build();
        GitHubProperties properties = new GitHubProperties("https://api.github.test", "t", "s",
                Duration.ofSeconds(5), Duration.ofSeconds(5), 2, Duration.ofSeconds(90));
        client = new GitHubClient(builder.build(), properties, sleeps::add, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void resolvesCommitSha() {
        String sha = "a".repeat(40);
        server.expect(requestTo("https://api.github.test/repos/acme/shop/commits/main"))
                .andExpect(header(HttpHeaders.ACCEPT, "application/vnd.github.sha"))
                .andRespond(withSuccess(sha + "\n", MediaType.TEXT_PLAIN));

        assertThat(client.resolveCommitSha(REPO, "main")).isEqualTo(sha);
    }

    @Test
    void pagesThroughPullRequestFiles() {
        String fullPage = IntStream.range(0, 100)
                .mapToObj(i -> "{\"filename\":\"F" + i + ".java\",\"status\":\"modified\",\"additions\":1,\"deletions\":0,\"patch\":\"@@ -1 +1 @@\"}")
                .collect(Collectors.joining(",", "[", "]"));
        server.expect(requestTo("https://api.github.test/repos/acme/shop/pulls/7/files?per_page=100&page=1"))
                .andRespond(withSuccess(fullPage, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/repos/acme/shop/pulls/7/files?per_page=100&page=2"))
                .andRespond(withSuccess("[{\"filename\":\"Last.java\",\"status\":\"added\",\"previous_filename\":null}]",
                        MediaType.APPLICATION_JSON));

        List<GitHubModels.PullRequestFile> files = client.listPullRequestFiles(REPO, 7);

        assertThat(files).hasSize(101);
        assertThat(files.get(100).filename()).isEqualTo("Last.java");
        server.verify();
    }

    @Test
    void waitsForShortRateLimitThenRetries() {
        HttpHeaders limited = new HttpHeaders();
        limited.add("Retry-After", "3");
        server.expect(requestTo("https://api.github.test/repos/acme/shop"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(limited));
        server.expect(requestTo("https://api.github.test/repos/acme/shop"))
                .andRespond(withSuccess("{\"full_name\":\"acme/shop\",\"default_branch\":\"main\",\"private\":false}",
                        MediaType.APPLICATION_JSON));

        assertThat(client.getRepository(REPO).defaultBranch()).isEqualTo("main");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void failsFastWhenPrimaryLimitResetsTooLate() {
        HttpHeaders limited = new HttpHeaders();
        limited.add("X-RateLimit-Remaining", "0");
        limited.add("X-RateLimit-Reset", String.valueOf(NOW.plusSeconds(1800).getEpochSecond()));
        server.expect(requestTo("https://api.github.test/repos/acme/shop"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN).headers(limited));

        assertThatThrownBy(() -> client.getRepository(REPO))
                .isInstanceOf(GitHubRateLimitException.class)
                .hasMessageContaining("1801s");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void plainForbiddenIsNotRetried() {
        server.expect(requestTo("https://api.github.test/repos/acme/shop/pulls/1"))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThatThrownBy(() -> client.getPullRequest(REPO, 1))
                .isInstanceOf(GitHubApiException.class)
                .satisfies(e -> assertThat(((GitHubApiException) e).status()).isEqualTo(403));
    }

    @Test
    void postsCommentReviewsOnly() {
        server.expect(requestTo("https://api.github.test/repos/acme/shop/pulls/3/reviews"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.event").value("COMMENT"))
                .andExpect(jsonPath("$.commit_id").value("abc"))
                .andExpect(jsonPath("$.comments[0].side").value("RIGHT"))
                .andExpect(jsonPath("$.comments[0].line").value(12))
                .andRespond(withSuccess("{\"id\":99,\"html_url\":\"https://github.com/acme/shop/pull/3#r99\"}",
                        MediaType.APPLICATION_JSON));

        var created = client.createReview(REPO, 3,
                CreateReview.comment("abc", "Summary", List.of(ReviewComment.right("A.java", 12, "Check null"))));

        assertThat(created.id()).isEqualTo(99);
        assertThatThrownBy(() -> client.createReview(REPO, 3, new CreateReview("abc", "x", "APPROVE", List.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
