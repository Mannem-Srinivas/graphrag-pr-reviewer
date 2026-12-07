package com.graphrag.reviewer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Request to index a repository. Authentication is never part of the request: the server uses its own
 * {@code GITHUB_TOKEN}.
 *
 * @param branch optional branch, tag or commit; the repository's default branch when absent
 */
public record IndexRepositoryRequest(
        @NotBlank @Size(max = 300) String repoUrl,
        @Size(max = 200) @Pattern(regexp = "[A-Za-z0-9._/-]+", message = "contains unsupported characters") String branch) {
}
