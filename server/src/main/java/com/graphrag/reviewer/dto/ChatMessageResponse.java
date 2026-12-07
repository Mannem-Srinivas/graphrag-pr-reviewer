package com.graphrag.reviewer.dto;

/** @param role {@code user} or {@code assistant} */
public record ChatMessageResponse(String role, String content) {
}
