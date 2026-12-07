package com.graphrag.reviewer.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * The reviewer model's structured answer. Spring AI derives a JSON schema from this record and the
 * response is converted back into it; Bean Validation then rejects incomplete answers so they can be retried.
 */
public record PullRequestReviewResult(
        @NotBlank @Size(max = 4000) @JsonPropertyDescription("2-5 sentence summary of what the PR changes and its main risks") String overallSummary,
        @NotNull RiskLevel riskScore,
        @NotNull @JsonPropertyDescription("Classes/methods/modules affected by the change, including indirect callers") List<@NotBlank String> impactedComponents,
        @NotNull List<@Valid @NotNull ReviewComment> comments) {
}
