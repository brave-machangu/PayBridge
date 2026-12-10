package com.paybridge.paybridge.exception;

/** The transfer's current status does not allow the requested change. Mapped to HTTP 409. */
public class InvalidTransferStateException extends RuntimeException {

    public InvalidTransferStateException(String message) {
        super(message);
    }
}
