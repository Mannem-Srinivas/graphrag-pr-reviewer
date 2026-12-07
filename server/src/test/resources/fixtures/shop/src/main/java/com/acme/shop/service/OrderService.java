package com.acme.shop.service;

import com.acme.shop.model.Order;
import com.acme.shop.repo.OrderRepository;

/** Coordinates order placement. */
public class OrderService implements Service {

    private final OrderRepository repository;
    private final AuditLog audit;

    public OrderService(OrderRepository repository, AuditLog audit) {
        this.repository = repository;
        this.audit = audit;
    }

    /**
     * Places an order. Validates it, stores it and writes an audit entry.
     */
    public Order place(String id, int quantity) {
        Order order = new Order(id, quantity);
        validate(order);
        repository.save(order);
        audit.log("placed " + id);
        return order;
    }

    private void validate(Order order) {
        if (!order.hasItems()) {
            throw new IllegalArgumentException("empty order");
        }
    }

    @Override
    public void start() {
    }
}
