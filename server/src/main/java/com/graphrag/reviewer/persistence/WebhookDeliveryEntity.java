package com.graphrag.reviewer.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Log of every GitHub webhook delivery. The primary key is GitHub's {@code X-GitHub-Delivery} id, so a
 * redelivered event collides on insert and is recognised as a duplicate without reprocessing.
 */
@Entity
@Table(name = "webhook_delivery")
public class WebhookDeliveryEntity {

    @Id
    private String deliveryId;

    @Column(nullable = false)
    private String eventType;

    private String action;
    private String repositoryFullName;
    private Integer prNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DeliveryStatus status;

    private String errorMessage;

    @Column(nullable = false, updatable = false)
    private Instant receivedAt;

    private Instant processedAt;

    protected WebhookDeliveryEntity() {
    }

    public WebhookDeliveryEntity(String deliveryId, String eventType, String action,
                                 String repositoryFullName, Integer prNumber, DeliveryStatus status) {
        this.deliveryId = deliveryId;
        this.eventType = eventType;
        this.action = action;
        this.repositoryFullName = repositoryFullName;
        this.prNumber = prNumber;
        this.status = status;
    }

    @PrePersist
    void onCreate() {
        receivedAt = Instant.now();
    }

    public void markProcessing() {
        this.status = DeliveryStatus.PROCESSING;
    }

    public void markProcessed() {
        this.status = DeliveryStatus.PROCESSED;
        this.processedAt = Instant.now();
    }

    public void markFailed(String message) {
        this.status = DeliveryStatus.FAILED;
        this.errorMessage = message;
        this.processedAt = Instant.now();
    }

    public String getDeliveryId() { return deliveryId; }
    public String getEventType() { return eventType; }
    public String getAction() { return action; }
    public String getRepositoryFullName() { return repositoryFullName; }
    public Integer getPrNumber() { return prNumber; }
    public DeliveryStatus getStatus() { return status; }
    public String getErrorMessage() { return errorMessage; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getProcessedAt() { return processedAt; }
}
