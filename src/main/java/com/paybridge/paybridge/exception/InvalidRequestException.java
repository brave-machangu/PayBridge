package com.paybridge.paybridge.exception;

/** The request is invalid or breaks a business rule. Mapped to HTTP 400. */
public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
