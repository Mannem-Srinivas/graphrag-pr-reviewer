package com.acme.shop.model;

public record Order(String id, int quantity) {

    /** Returns true when the order has items. Used by validation. */
    public boolean hasItems() {
        return quantity > 0;
    }
}
