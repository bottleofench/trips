package com.tbank.trips.dto;

import java.time.LocalDate;

public record CreateTripRequest(
        String origin,
        String destination,
        LocalDate departureDate,
        LocalDate returnDate,
        int guests,
        boolean withInsurance,
        boolean withTransfer
) {
    public void validate() {
        if (origin == null || origin.isBlank()) {
            throw new IllegalArgumentException("origin must not be blank");
        }
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("destination must not be blank");
        }
        if (departureDate == null || returnDate == null) {
            throw new IllegalArgumentException("departureDate and returnDate are required");
        }
        if (returnDate.isBefore(departureDate)) {
            throw new IllegalArgumentException("returnDate must not be before departureDate");
        }
        if (guests <= 0) {
            throw new IllegalArgumentException("guests must be greater than 0");
        }
    }
}