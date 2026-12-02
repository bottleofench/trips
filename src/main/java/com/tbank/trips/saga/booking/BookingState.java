package com.tbank.trips.saga.booking;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.domain.booking.ChangePhase;
import com.tbank.trips.domain.booking.ChangeStatus;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.domain.booking.StepStatus;
import com.tbank.trips.domain.booking.TripStatus;
import com.tbank.trips.domain.booking.TripType;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.dto.booking.HotelStay;
import com.tbank.trips.dto.booking.TripSnapshot.BookedFlight;
import com.tbank.trips.dto.booking.TripSnapshot.BookedHotel;
import com.tbank.trips.dto.booking.TripSnapshot.ExtraBooking;
import com.tbank.trips.dto.booking.TripSnapshot.HotelChangeSnapshot;
import com.tbank.trips.dto.booking.TripSnapshot;
import com.tbank.trips.messaging.CommandAction;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BookingState {
    enum Slot {
        OUTBOUND(StepType.FLIGHT), RETURN(StepType.FLIGHT), HOTEL(StepType.HOTEL),
        INSURANCE(StepType.INSURANCE), TRANSFER(StepType.TRANSFER), NEW_HOTEL(StepType.HOTEL),
        NEW_TRANSFER(StepType.TRANSFER), OLD_HOTEL(StepType.HOTEL), OLD_TRANSFER(StepType.TRANSFER);

        final StepType step;

        Slot(StepType step) {
            this.step = step;
        }
    }

    enum Cancellation { TIMED_OUT_BOOK, TRIP, OLD_HOTEL_STAY, NEW_HOTEL_STAY }

    public String orderId;
    public TripType tripType;
    public String origin;
    public String destination;
    public LocalDate departureDate;
    public LocalDate returnDate;
    public int guests;
    public TripStatus status = TripStatus.IN_PROGRESS;
    public Direction waitingDirection;
    public String failureReason;
    public boolean userCancellation;

    public FlightOffer outboundOffer;
    public FlightOffer returnOffer;
    public HotelOffer hotelOffer;
    public HotelStay hotelStay;
    public Reservation outbound;
    public Reservation inbound;
    public Reservation hotel;
    public Reservation insurance;
    public Reservation transfer;
    public HotelChange hotelChange;
    public List<Pending> pending = new ArrayList<>();

    static final class Reservation {
        public String key;
        public String offerId;
        public StepStatus status;
        public String bookingId;
        public String error;
        public long price;

        static Reservation requested(String offerId, long price) {
            var booking = new Reservation();
            booking.key = "v2:" + UUID.randomUUID();
            booking.offerId = offerId;
            booking.status = StepStatus.PENDING;
            booking.price = price;
            return booking;
        }

        static Reservation skipped() {
            var booking = new Reservation();
            booking.status = StepStatus.NOT_REQUESTED;
            return booking;
        }

        boolean confirmed() {
            return status == StepStatus.SUCCESS;
        }

        void succeed(String id) {
            status = StepStatus.SUCCESS;
            bookingId = id;
            error = null;
        }

        void fail(String reason) {
            status = StepStatus.FAILED;
            error = reason;
        }

        void cancel() {
            status = StepStatus.CANCELLED;
        }

        ExtraBooking extra() {
            return new ExtraBooking(status, bookingId, price);
        }

        long includedPrice() {
            return status == StepStatus.SUCCESS || status == StepStatus.PENDING ? price : 0;
        }
    }

    static final class HotelChange {
        public String id = UUID.randomUUID().toString();
        public ChangeStatus status = ChangeStatus.IN_PROGRESS;
        public ChangePhase phase;
        public String failureReason;
        public HotelOffer requestedHotel;
        public Reservation newHotel;
        public Reservation newTransfer;
        public Reservation oldHotel;
        public Reservation oldTransfer;
    }

    static final class Pending {
        public Slot slot;
        public String bookingKey;
        public CommandAction action;
        public Cancellation reason;
        public String bookFailure;
        public String lastCancelError;
        public int attempts;
        public Instant deadline;

        Pending() {}

        Pending(Slot slot, String bookingKey, CommandAction action, Cancellation reason, String bookFailure) {
            this.slot = slot;
            this.bookingKey = bookingKey;
            this.action = action;
            this.reason = reason;
            this.bookFailure = bookFailure;
        }
    }

    Reservation reservation(Slot slot) {
        return switch (slot) {
            case OUTBOUND -> outbound;
            case RETURN -> inbound;
            case HOTEL -> hotel;
            case INSURANCE -> insurance;
            case TRANSFER -> transfer;
            case NEW_HOTEL -> hotelChange.newHotel;
            case NEW_TRANSFER -> hotelChange.newTransfer;
            case OLD_HOTEL -> hotelChange.oldHotel;
            case OLD_TRANSFER -> hotelChange.oldTransfer;
        };
    }

    boolean changesRequireResolution() {
        return hotelChange != null && (hotelChange.status == ChangeStatus.IN_PROGRESS
                || hotelChange.status == ChangeStatus.NEEDS_REVIEW);
    }

    boolean manualReview() {
        return status == TripStatus.COMPENSATION_FAILED
                || (hotelChange != null && hotelChange.status == ChangeStatus.NEEDS_REVIEW);
    }

    Instant nextDeadline() {
        if (manualReview()) return null;
        return pending.stream().map(command -> command.deadline).min(Instant::compareTo).orElse(null);
    }

    TripSnapshot snapshot(String idempotencyKey, Instant updatedAt, String operationId) {
        List<BookedFlight> flights = new ArrayList<>(2);
        flights.add(bookedFlight(outboundOffer, Direction.OUTBOUND, outbound));
        if (returnOffer != null) flights.add(bookedFlight(returnOffer, Direction.RETURN, inbound));

        BookedHotel bookedHotel = hotelOffer == null ? null : bookedHotel(hotelOffer, hotelStay, hotel);
        HotelChangeSnapshot change = hotelChange == null ? null : new HotelChangeSnapshot(
                hotelChange.id, hotelChange.status, hotelChange.phase,
                hotelChange.requestedHotel == null ? null : hotelChange.requestedHotel.id(), hotelChange.failureReason);
        long total = outbound.includedPrice() + inbound.includedPrice() + hotel.includedPrice()
                + transfer.includedPrice() + insurance.includedPrice();

        return new TripSnapshot(orderId, idempotencyKey, tripType, origin, destination, departureDate, returnDate,
                guests, status, List.copyOf(flights), bookedHotel, hotelStay, insurance.extra(), transfer.extra(),
                change, total, "RUB", failureReason, updatedAt, waitingDirection, operationId);
    }

    private static BookedFlight bookedFlight(FlightOffer flight, Direction direction, Reservation reservation) {
        return new BookedFlight(flight.id(), flight.origin(), flight.destination(), flight.date(),
                flight.arrivalDate(), flight.departureTime(), flight.arrivalTime(), flight.departureAirport(),
                flight.arrivalAirport(), flight.airline(), flight.flightNumber(), flight.durationMinutes(),
                flight.price(), direction, reservation.status, reservation.bookingId);
    }

    private static BookedHotel bookedHotel(HotelOffer hotel, HotelStay stay, Reservation reservation) {
        return new BookedHotel(hotel.id(), hotel.name(), hotel.destination(), hotel.location(),
                hotel.distanceMeters(), hotel.rating(), hotel.reviews(), hotel.photoKey(), hotel.price(),
                stay.checkInDate(), stay.checkOutDate(), reservation.status, reservation.bookingId);
    }
}
