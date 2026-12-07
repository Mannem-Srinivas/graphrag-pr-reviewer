package com.graphrag.reviewer.dto;

/**
 * A {@code filePath:line} reference found in an answer.
 *
 * @param verified {@code true} when the cited lines lie within code that was actually retrieved for the
 *                 answer; unverified citations may be hallucinated and are flagged in the UI
 */
public record ChatCitation(String filePath, int startLine, int endLine, boolean verified) {
}
