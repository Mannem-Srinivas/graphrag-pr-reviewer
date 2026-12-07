package com.acme.shop.service;

import com.acme.shop.model.Order;
import com.acme.shop.repo.OrderRepository;

public class FastOrderService extends OrderService {

    public FastOrderService(OrderRepository repository, AuditLog audit) {
        super(repository, audit);
    }

    @Override
    public Order place(String id, int quantity) {
        return super.place(id, quantity);
    }
}
