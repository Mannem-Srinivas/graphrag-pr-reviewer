package com.acme.shop.repo;

import com.acme.shop.model.Order;

public interface OrderRepository {
    void save(Order order);
}
