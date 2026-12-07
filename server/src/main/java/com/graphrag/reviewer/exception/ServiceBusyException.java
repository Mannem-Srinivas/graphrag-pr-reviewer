package com.graphrag.reviewer.exception;

/** A bounded work queue is full; mapped to HTTP 503 so the client can retry later. */
public class ServiceBusyException extends RuntimeException {

    public ServiceBusyException(String message) {
        super(message);
    }
}
