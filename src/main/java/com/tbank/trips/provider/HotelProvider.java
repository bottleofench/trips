package com.tbank.trips.provider;

import com.tbank.trips.dto.BookingResult;

public interface HotelProvider {
    BookingResult book(String idempotencyKey);
    void cancel(String bookingId);
}