package com.tbank.trips.messaging;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tbank.trips.domain.StepType;
import com.tbank.trips.dto.CreateTripRequest;

import java.time.LocalDate;

public record StepCommand(String orderId, StepType step, CommandAction action,
                          String bookingKey, String bookingId, CreateTripRequest trip,
                          @JsonInclude(JsonInclude.Include.NON_NULL) BookingDetails booking) {
    public StepCommand(String orderId, StepType step, CommandAction action,
                       String bookingKey, String bookingId, CreateTripRequest trip) {
        this(orderId, step, action, bookingKey, bookingId, trip, null);
    }

    public static boolean isV2BookingKey(String key) {
        return key != null && key.startsWith("v2:");
    }

    public record BookingDetails(String offerId, String direction, String hotelId,
                                 LocalDate checkInDate, LocalDate checkOutDate) {}
}
