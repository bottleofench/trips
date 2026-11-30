package com.tbank.trips.provider;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;

public interface InsuranceProvider {
    BookingResult book(CreateTripRequest r, String idempotencyKey);
    void cancel(String bookingId);
}