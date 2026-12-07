package com.graphrag.reviewer.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Subsets of GitHub REST API payloads, mapped field-by-field from GitHub's snake_case JSON. */
public final class GitHubModels {

    private GitHubModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Repository(
            @JsonProperty("full_name") String fullName,
            @JsonProperty("default_branch") String defaultBranch,
            @JsonProperty("private") boolean isPrivate) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GitRef(String ref, String sha) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequest(int number, String title, String state, GitRef head, GitRef base) {
    }

    /**
     * One changed file of a pull request.
     *
     * @param patch unified diff of the file; absent for binary files and very large diffs
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequestFile(
            String filename,
            String status,
            int additions,
            int deletions,
            String patch,
            @JsonProperty("previous_filename") String previousFilename) {
    }

    /** An inline comment on the new (RIGHT) side of the diff. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReviewComment(String path, int line, String side, String body) {

        public static ReviewComment right(String path, int line, String body) {
            return new ReviewComment(path, line, "RIGHT", body);
        }
    }

    /** Body of {@code POST /repos/{owner}/{repo}/pulls/{number}/reviews}; always {@code event=COMMENT}. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record CreateReview(
            @JsonProperty("commit_id") String commitId,
            String body,
            String event,
            List<ReviewComment> comments) {

        public static CreateReview comment(String commitId, String body, List<ReviewComment> comments) {
            return new CreateReview(commitId, body, "COMMENT", comments);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreatedReview(long id, @JsonProperty("html_url") String htmlUrl) {
    }
}
