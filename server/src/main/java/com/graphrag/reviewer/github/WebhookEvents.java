package com.graphrag.reviewer.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.graphrag.reviewer.github.GitHubModels.GitRef;

/** The parts of GitHub webhook payloads this application reads; everything else is ignored. */
public final class WebhookEvents {

    private WebhookEvents() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequestEvent(
            String action,
            int number,
            @JsonProperty("pull_request") PullRequestPayload pullRequest,
            RepositoryPayload repository) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PullRequestPayload(int number, String title, String state, boolean draft, GitRef head, GitRef base) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RepositoryPayload(@JsonProperty("full_name") String fullName) {
    }
}
