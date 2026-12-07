package com.graphrag.reviewer.dto;

import java.util.UUID;

/** Returned with 202 when a review is queued; poll {@code GET /api/reviews/{reviewId}}. */
public record ReviewAcceptedResponse(String status, UUID reviewId) {
}
