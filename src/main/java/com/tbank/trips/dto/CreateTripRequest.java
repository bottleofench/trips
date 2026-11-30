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
) {}