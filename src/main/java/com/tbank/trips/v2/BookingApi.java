package com.tbank.trips.v2;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class BookingApi {
    private BookingApi() {}

    public enum TripType { ONE_WAY, ROUND_TRIP }
    public enum Direction { OUTBOUND, RETURN }
    public enum TripStatus {
        IN_PROGRESS, WAITING_FOR_FLIGHT, WAITING_FOR_HOTEL, COMPLETED,
        COMPENSATING, COMPENSATION_FAILED, FAILED, CANCELLED
    }
    public enum StepStatus { PENDING, SUCCESS, FAILED, CANCELLED, NOT_REQUESTED }
    public enum ChangeStatus { IN_PROGRESS, SUCCEEDED, FAILED, NEEDS_REVIEW }
    public enum ChangePhase {
        BOOKING_NEW_HOTEL, BOOKING_NEW_TRANSFER,
        CANCELLING_NEW_TRANSFER, CANCELLING_NEW_HOTEL,
        CANCELLING_OLD_TRANSFER, CANCELLING_OLD_HOTEL,
        DONE
    }

    public record CreateTrip(
            TripType tripType, String origin, String destination, LocalDate departureDate, LocalDate returnDate,
            int guests, String outboundFlightId, String returnFlightId, HotelSelection hotel,
            boolean withInsurance, boolean withTransfer) {}
    public record HotelSelection(String hotelId, LocalDate checkInDate, LocalDate checkOutDate) {}
    public record FlightChoice(String flightId) {}
    public record HotelChoice(@JsonProperty(required = true) String hotelId) {}

    public record FlightOffer(
            String id, String origin, String destination, LocalDate date, LocalDate arrivalDate,
            String departureTime, String arrivalTime, String departureAirport, String arrivalAirport,
            String airline, String flightNumber, int durationMinutes, long price) {}
    public record HotelOffer(
            String id, String name, String destination, String location, int distanceMeters,
            double rating, int reviews, String photoKey, long price) {}
    public record Extras(long insurance, long transfer, String currency) {}

    public record BookedFlight(
            String id, String origin, String destination, LocalDate date, LocalDate arrivalDate,
            String departureTime, String arrivalTime, String departureAirport, String arrivalAirport,
            String airline, String flightNumber, int durationMinutes, long price,
            Direction direction, StepStatus status, String bookingId) {
        static BookedFlight of(FlightOffer flight, Direction direction, BookingState.Reservation reservation) {
            return new BookedFlight(flight.id(), flight.origin(), flight.destination(), flight.date(),
                    flight.arrivalDate(), flight.departureTime(), flight.arrivalTime(), flight.departureAirport(),
                    flight.arrivalAirport(), flight.airline(), flight.flightNumber(), flight.durationMinutes(),
                    flight.price(), direction, reservation.status, reservation.bookingId);
        }
    }
    public record BookedHotel(
            String id, String name, String destination, String location, int distanceMeters, double rating,
            int reviews, String photoKey, long price, LocalDate checkInDate, LocalDate checkOutDate,
            StepStatus status, String bookingId) {
        static BookedHotel of(HotelOffer hotel, HotelStay stay, BookingState.Reservation reservation) {
            return new BookedHotel(hotel.id(), hotel.name(), hotel.destination(), hotel.location(),
                    hotel.distanceMeters(), hotel.rating(), hotel.reviews(), hotel.photoKey(), hotel.price(),
                    stay.checkInDate(), stay.checkOutDate(), reservation.status, reservation.bookingId);
        }
    }
    public record HotelStay(LocalDate checkInDate, LocalDate checkOutDate) {}
    public record ExtraBooking(StepStatus status, String bookingId, long price) {}
    public record HotelChangeSnapshot(
            String id, ChangeStatus status, ChangePhase phase, String hotelId, String failureReason) {}
    public record TripSnapshot(
            String id, String idempotencyKey, TripType tripType, String origin, String destination,
            LocalDate departureDate, LocalDate returnDate, int guests, TripStatus status,
            List<BookedFlight> flights, BookedHotel hotel, HotelStay hotelStay,
            ExtraBooking insurance, ExtraBooking transfer, HotelChangeSnapshot hotelChange,
            long totalPrice, String currency, String failureReason, Instant updatedAt, Direction waitingDirection,
            @JsonInclude(JsonInclude.Include.NON_NULL) String operationId) {}
}
