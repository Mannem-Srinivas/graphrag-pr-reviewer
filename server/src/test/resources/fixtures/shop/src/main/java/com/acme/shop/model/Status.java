package com.acme.shop.model;

public enum Status {
    NEW,
    PAID;

    boolean isFinal() {
        return this == PAID;
    }
}
