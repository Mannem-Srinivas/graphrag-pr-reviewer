package com.graphrag.reviewer.github;

/** A downloaded or extracted archive exceeded its configured size limit. */
public class ArchiveTooLargeException extends RuntimeException {

    public ArchiveTooLargeException(String message) {
        super(message);
    }
}
