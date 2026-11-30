package com.tbank.trips.dto;

public record BookingResult(boolean success, String bookingId, String error) {
    public static BookingResult ok(String id)      { return new BookingResult(true, id, null); }
    public static BookingResult fail(String reason){ return new BookingResult(false, null, reason); }
}