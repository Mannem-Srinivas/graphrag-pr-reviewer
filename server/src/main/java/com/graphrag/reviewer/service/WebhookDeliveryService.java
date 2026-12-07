package com.graphrag.reviewer.service;

import com.graphrag.reviewer.persistence.DeliveryStatus;
import com.graphrag.reviewer.persistence.WebhookDeliveryEntity;
import com.graphrag.reviewer.persistence.WebhookDeliveryRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotency ledger for webhook deliveries, keyed by {@code X-GitHub-Delivery}.
 *
 * <p>GitHub redelivers on timeouts and lets users redeliver manually, so the same delivery id can arrive
 * more than once. The first arrival inserts the row; later ones are duplicates, except that a delivery
 * whose processing {@code FAILED} may be retried (that is what manual redelivery is for). Two concurrent
 * first arrivals race on the primary key, and the loser surfaces as a {@code DataIntegrityViolationException}
 * that the caller treats as a duplicate.
 */
@Service
public class WebhookDeliveryService {

    public enum Registration { NEW, RETRY, DUPLICATE }

    private final WebhookDeliveryRepository deliveries;

    public WebhookDeliveryService(WebhookDeliveryRepository deliveries) {
        this.deliveries = deliveries;
    }

    @Transactional
    public Registration registerForProcessing(String deliveryId, String event, String action, String repository,
                                              Integer prNumber) {
        Optional<WebhookDeliveryEntity> existing = deliveries.findById(deliveryId);
        if (existing.isPresent()) {
            if (existing.get().getStatus() == DeliveryStatus.FAILED) {
                existing.get().markProcessing();
                return Registration.RETRY;
            }
            return Registration.DUPLICATE;
        }
        deliveries.saveAndFlush(new WebhookDeliveryEntity(deliveryId, event, action, repository, prNumber,
                DeliveryStatus.PROCESSING));
        return Registration.NEW;
    }

    @Transactional
    public boolean recordIgnored(String deliveryId, String event, String action, String repository, Integer prNumber) {
        if (deliveries.existsById(deliveryId)) {
            return false;
        }
        WebhookDeliveryEntity delivery = new WebhookDeliveryEntity(deliveryId, event, action, repository, prNumber,
                DeliveryStatus.IGNORED);
        delivery.markIgnored();
        deliveries.saveAndFlush(delivery);
        return true;
    }
}
