package com.tbank.trips.dto;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;

import java.time.Instant;

public record TripOrderResponse(
        String id,
        String idempotencyKey,
        TripStatus status,
        String flightBookingId,
        StepStatus flightStatus,
        String hotelBookingId,
        StepStatus hotelStatus,
        String insuranceBookingId,
        StepStatus insuranceStatus,
        String transferBookingId,
        StepStatus transferStatus,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {
    public static TripOrderResponse from(TripOrder order) {
        return new TripOrderResponse(
                order.getId(),
                order.getIdempotencyKey(),
                order.getStatus(),
                order.getFlightBookingId(),
                order.getFlightStatus(),
                order.getHotelBookingId(),
                order.getHotelStatus(),
                order.getInsuranceBookingId(),
                order.getInsuranceStatus(),
                order.getTransferBookingId(),
                order.getTransferStatus(),
                order.getFailureReason(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}