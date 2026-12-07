package com.graphrag.reviewer.persistence;

/** What started a review: a GitHub webhook or the internal manual endpoint. */
public enum TriggerSource {
    WEBHOOK, MANUAL
}
