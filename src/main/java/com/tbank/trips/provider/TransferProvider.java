package com.tbank.trips.provider;

import com.tbank.trips.dto.BookingResult;

public interface TransferProvider {
    BookingResult book(String idempotencyKey);
    void cancel(String bookingId);
}