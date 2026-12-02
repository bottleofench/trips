package com.tbank.trips.exception;

public class InvalidOrderStateException extends RuntimeException {
    public InvalidOrderStateException(String detail) {
        super(detail);
    }
}
