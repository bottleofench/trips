package com.tbank.trips.messaging;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.tbank.trips.domain.StepType;

import java.time.LocalDate;

// Commands already queued in Kafka may still contain the former trip field.
@JsonIgnoreProperties(ignoreUnknown = true)
public record StepCommand(String orderId, StepType step, CommandAction action,
                          String bookingKey, String bookingId,
                          @JsonInclude(JsonInclude.Include.NON_NULL) BookingDetails booking) {
    public static boolean isV2BookingKey(String key) {
        return key != null && key.startsWith("v2:");
    }

    public record BookingDetails(String offerId, String direction, String hotelId,
                                 LocalDate checkInDate, LocalDate checkOutDate) {}
}
