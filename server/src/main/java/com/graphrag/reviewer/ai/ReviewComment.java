package com.graphrag.reviewer.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** One finding produced by the reviewer model (structured output). */
public record ReviewComment(
        @NotBlank @JsonPropertyDescription("Path of the changed file exactly as shown in the diff header") String filePath,
        @Positive @JsonPropertyDescription("Line number on the NEW side of the diff (a '+' or context line)") int lineNumber,
        @NotNull Severity severity,
        @NotNull Category category,
        @NotBlank @Size(max = 2000) @JsonPropertyDescription("What is wrong and why it matters, referencing callers/callees when relevant") String issueDescription,
        @Size(max = 2000) @JsonPropertyDescription("Concrete fix; may be empty") String suggestedFix) {
}
