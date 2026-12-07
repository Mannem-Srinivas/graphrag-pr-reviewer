package com.graphrag.reviewer.persistence;

/** Processing state of a GitHub webhook delivery. */
public enum DeliveryStatus {
    RECEIVED, IGNORED, PROCESSING, PROCESSED, FAILED
}
