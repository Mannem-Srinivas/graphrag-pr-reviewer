package com.graphrag.reviewer.exception;

/** The request conflicts with current state (e.g. an indexing job is already running); mapped to HTTP 409. */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
