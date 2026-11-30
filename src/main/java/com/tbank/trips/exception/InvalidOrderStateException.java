package com.tbank.trips.exception;

import com.tbank.trips.domain.TripStatus;

public class InvalidOrderStateException extends RuntimeException {
    public InvalidOrderStateException(String id, TripStatus status) {
        super("Order " + id + " cannot be cancelled in status " + status);
    }
}