package com.acme.shop.service;

import org.external.metrics.Metrics;

public class AuditLog {

    private final Metrics metrics;

    public AuditLog(Metrics metrics) {
        this.metrics = metrics;
    }

    public void log(String message) {
        metrics.record(message);
    }
}
