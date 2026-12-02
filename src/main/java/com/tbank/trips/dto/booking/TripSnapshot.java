package com.tbank.trips.dto.booking;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tbank.trips.domain.booking.ChangePhase;
import com.tbank.trips.domain.booking.ChangeStatus;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.domain.booking.StepStatus;
import com.tbank.trips.domain.booking.TripStatus;
import com.tbank.trips.domain.booking.TripType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Schema(description = "Текущее состояние заказа и его бронирований")
public record TripSnapshot(
        String id, String idempotencyKey, TripType tripType, String origin, String destination,
        LocalDate departureDate, LocalDate returnDate, int guests, TripStatus status,
        List<BookedFlight> flights, BookedHotel hotel, HotelStay hotelStay,
        ExtraBooking insurance, ExtraBooking transfer, HotelChangeSnapshot hotelChange,
        long totalPrice, String currency, String failureReason, Instant updatedAt, Direction waitingDirection,
        @JsonInclude(JsonInclude.Include.NON_NULL) String operationId) {

    public record BookedFlight(
            String id, String origin, String destination, LocalDate date, LocalDate arrivalDate,
            String departureTime, String arrivalTime, String departureAirport, String arrivalAirport,
            String airline, String flightNumber, int durationMinutes, long price,
            Direction direction, StepStatus status, String bookingId) {}

    public record BookedHotel(
            String id, String name, String destination, String location, int distanceMeters, double rating,
            int reviews, String photoKey, long price, LocalDate checkInDate, LocalDate checkOutDate,
            StepStatus status, String bookingId) {}

    public record ExtraBooking(StepStatus status, String bookingId, long price) {}

    public record HotelChangeSnapshot(
            String id, ChangeStatus status, ChangePhase phase, String hotelId, String failureReason) {}
}
