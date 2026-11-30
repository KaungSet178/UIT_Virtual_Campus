package com.kaung.uit_virtual_campus.exception;

/** A feature that depends on an external service that isn't configured or reachable. */
public class ServiceUnavailableException extends RuntimeException {

    public ServiceUnavailableException(String message) {
        super(message);
    }
}
