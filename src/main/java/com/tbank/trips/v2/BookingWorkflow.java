package com.tbank.trips.v2;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.messaging.CommandAction;
import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.outbox.Outbox;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.saga.SagaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

import static com.tbank.trips.v2.BookingApi.*;
import static com.tbank.trips.v2.BookingState.*;
import static com.tbank.trips.v2.BookingState.Slot.*;

@Slf4j
@Component
@Orchestrator
@RequiredArgsConstructor
class BookingWorkflow {
    private static final List<Slot> TRIP_CANCEL_ORDER = List.of(TRANSFER, INSURANCE, HOTEL, RETURN, OUTBOUND);
    private static final List<Slot> AFTER_FLIGHTS = List.of(HOTEL, INSURANCE, TRANSFER);

    private final Outbox outbox;
    private final SagaProperties properties;

    void start(BookingState trip) {
        book(trip, OUTBOUND);
        if (trip.returnOffer != null) book(trip, RETURN);
    }

    void reselectFlight(BookingState trip, Direction direction, FlightOffer offer) {
        Slot slot = direction == Direction.OUTBOUND ? OUTBOUND : RETURN;
        var reservation = Reservation.requested(offer.id(), offer.price());
        if (slot == OUTBOUND) {
            trip.outboundOffer = offer;
            trip.outbound = reservation;
        } else {
            trip.returnOffer = offer;
            trip.inbound = reservation;
        }
        resumeInitialBooking(trip);
        book(trip, slot);
    }

    void reselectInitialHotel(BookingState trip, HotelOffer offer) {
        trip.hotelOffer = offer;
        trip.hotel = offer == null ? Reservation.skipped() : Reservation.requested(offer.id(), offer.price());
        if (offer == null) {
            trip.transfer = Reservation.skipped();
        } else if (trip.transfer.status == StepStatus.PENDING) {
            trip.transfer.offerId = offer.id();
        }
        resumeInitialBooking(trip);
        advanceInitial(trip);
    }

    void changeHotel(BookingState trip, HotelOffer offer, long transferPrice) {
        var change = new HotelChange();
        change.requestedHotel = offer;
        change.oldHotel = trip.hotel;
        change.oldTransfer = trip.transfer;
        trip.hotelChange = change;

        if (offer == null) {
            cancelOldHotelStay(trip);
            return;
        }
        change.newHotel = Reservation.requested(offer.id(), offer.price());
        if (trip.transfer.confirmed()) {
            change.newTransfer = Reservation.requested(offer.id(), transferPrice);
        }
        change.phase = ChangePhase.BOOKING_NEW_HOTEL;
        book(trip, NEW_HOTEL);
    }

    void cancelTrip(BookingState trip) {
        trip.userCancellation = true;
        trip.failureReason = null;
        beginTripCancellation(trip);
    }

    boolean onReply(BookingState trip, StepReply reply) {
        if (trip.manualReview()) return false;
        Pending command = trip.pending.stream().filter(pending -> pending.action == reply.action()
                        && pending.slot.step == reply.step() && pending.bookingKey.equals(reply.bookingKey()))
                .findFirst().orElse(null);
        if (command == null) return false;

        if (command.action == CommandAction.CANCEL && !reply.success()) {
            String error = providerError(reply.error(), command.slot, "cancel failed");
            if (Objects.equals(command.lastCancelError, error)) return false;
            command.lastCancelError = error;
            return true;
        }

        trip.pending.remove(command);
        if (command.action == CommandAction.CANCEL) {
            onCancelled(trip, command);
        } else if (!reply.success()) {
            onBookFailed(trip, command.slot, providerError(reply.error(), command.slot, "rejected the booking"));
        } else if (reply.bookingId() == null || reply.bookingId().isBlank()) {
            cancelTimedOutBooking(trip, command.slot, command.slot.step + " provider returned no booking ID");
        } else {
            onBooked(trip, command.slot, reply.bookingId());
        }
        return true;
    }

    boolean onDeadline(BookingState trip, Instant now) {
        if (trip.manualReview()) return false;
        var expired = trip.pending.stream().filter(command -> !command.deadline.isAfter(now)).toList();
        for (Pending command : expired) {
            if (trip.manualReview()) break;
            if (command.action == CommandAction.BOOK) {
                trip.pending.remove(command);
                cancelTimedOutBooking(trip, command.slot, command.slot.step + " provider timed out");
            } else if (command.attempts >= Math.max(1, properties.maxCompensationAttempts())) {
                requireReview(trip, command);
            } else {
                dispatch(trip, command);
            }
        }
        return !expired.isEmpty();
    }

    private void onBooked(BookingState trip, Slot slot, String bookingId) {
        trip.reservation(slot).succeed(bookingId);
        if (slot == NEW_HOTEL && trip.hotelChange.newTransfer != null) {
            trip.hotelChange.phase = ChangePhase.BOOKING_NEW_TRANSFER;
            book(trip, NEW_TRANSFER);
        } else if (slot == NEW_HOTEL || slot == NEW_TRANSFER) {
            promoteHotel(trip);
        } else {
            advanceInitial(trip);
        }
    }

    private void onBookFailed(BookingState trip, Slot slot, String reason) {
        trip.reservation(slot).fail(reason);
        if (slot == NEW_HOTEL || slot == NEW_TRANSFER) {
            trip.hotelChange.failureReason = reason;
            cancelNewHotelStay(trip);
        } else if (slot == INSURANCE) {
            trip.failureReason = reason;
            beginTripCancellation(trip);
        } else {
            advanceInitial(trip);
        }
    }

    private void cancelTimedOutBooking(BookingState trip, Slot slot, String reason) {
        if (slot == NEW_HOTEL || slot == NEW_TRANSFER) {
            trip.hotelChange.failureReason = reason;
            trip.hotelChange.phase = slot == NEW_HOTEL
                    ? ChangePhase.CANCELLING_NEW_HOTEL : ChangePhase.CANCELLING_NEW_TRANSFER;
        }
        // The provider may have booked without sending a reply. Cancel by key before releasing this attempt.
        cancel(trip, slot, Cancellation.TIMED_OUT_BOOK, reason);
    }

    private void onCancelled(BookingState trip, Pending command) {
        if (command.reason == Cancellation.TIMED_OUT_BOOK) {
            onBookFailed(trip, command.slot, command.bookFailure);
            return;
        }
        trip.reservation(command.slot).cancel();
        switch (command.reason) {
            case TRIP -> cancelNextTripReservation(trip);
            case NEW_HOTEL_STAY -> cancelNewHotelStay(trip);
            case OLD_HOTEL_STAY -> {
                if (trip.hotelChange.requestedHotel == null) {
                    if (command.slot == OLD_TRANSFER) trip.transfer.cancel();
                    if (command.slot == OLD_HOTEL) {
                        trip.hotelOffer = null;
                        trip.hotel = Reservation.skipped();
                        if (trip.transfer.status == StepStatus.FAILED) trip.transfer = Reservation.skipped();
                        trip.failureReason = null;
                    }
                }
                cancelOldHotelStay(trip);
            }
            case TIMED_OUT_BOOK -> throw new IllegalStateException("Timed-out booking already handled");
        }
    }

    private void requireReview(BookingState trip, Pending command) {
        String reason = command.slot.step + " cancellation requires manual review after " + command.attempts
                + " attempts" + (command.lastCancelError == null ? "" : ": " + command.lastCancelError);
        reason = appendReason(command.bookFailure, reason);
        if (hotelChangeSlot(command.slot)) {
            trip.hotelChange.status = ChangeStatus.NEEDS_REVIEW;
            trip.hotelChange.failureReason = appendReason(trip.hotelChange.failureReason, reason);
        } else {
            trip.status = TripStatus.COMPENSATION_FAILED;
            trip.failureReason = appendReason(trip.failureReason, reason);
        }
        log.error("Cancellation needs manual review trip={} step={} bookingKey={}",
                trip.orderId, command.slot, command.bookingKey);
    }

    private static boolean hotelChangeSlot(Slot slot) {
        return slot == NEW_HOTEL || slot == NEW_TRANSFER || slot == OLD_HOTEL || slot == OLD_TRANSFER;
    }

    private void advanceInitial(BookingState trip) {
        if (!trip.pending.isEmpty()) return;
        if (trip.outbound.status == StepStatus.FAILED) {
            waitForFlight(trip, Direction.OUTBOUND, trip.outbound);
        } else if (trip.inbound.status == StepStatus.FAILED) {
            waitForFlight(trip, Direction.RETURN, trip.inbound);
        } else if (trip.hotel.status == StepStatus.FAILED) {
            trip.status = TripStatus.WAITING_FOR_HOTEL;
            trip.failureReason = trip.hotel.error;
        } else {
            AFTER_FLIGHTS.stream().filter(slot -> trip.reservation(slot).status == StepStatus.PENDING)
                    .findFirst().ifPresentOrElse(slot -> book(trip, slot), () -> {
                        trip.status = TripStatus.COMPLETED;
                        trip.failureReason = trip.transfer.error;
                    });
        }
    }

    private static void waitForFlight(BookingState trip, Direction direction, Reservation reservation) {
        trip.status = TripStatus.WAITING_FOR_FLIGHT;
        trip.waitingDirection = direction;
        trip.failureReason = reservation.error;
    }

    private static void resumeInitialBooking(BookingState trip) {
        trip.status = TripStatus.IN_PROGRESS;
        trip.waitingDirection = null;
        trip.failureReason = null;
    }

    private void beginTripCancellation(BookingState trip) {
        trip.status = TripStatus.COMPENSATING;
        trip.waitingDirection = null;
        for (Slot slot : TRIP_CANCEL_ORDER) {
            Reservation reservation = trip.reservation(slot);
            if (reservation.status == StepStatus.PENDING && trip.pending.stream().noneMatch(p -> p.slot == slot)) {
                reservation.cancel();
            }
        }
        trip.pending.clear();
        cancelNextTripReservation(trip);
    }

    private void cancelNextTripReservation(BookingState trip) {
        TRIP_CANCEL_ORDER.stream().filter(slot -> {
            var reservation = trip.reservation(slot);
            return reservation.confirmed() || reservation.status == StepStatus.PENDING;
        }).findFirst().ifPresentOrElse(slot -> cancel(trip, slot, Cancellation.TRIP, null),
                () -> trip.status = trip.userCancellation ? TripStatus.CANCELLED : TripStatus.FAILED);
    }

    private void promoteHotel(BookingState trip) {
        var change = trip.hotelChange;
        trip.hotelOffer = change.requestedHotel;
        trip.hotel = change.newHotel;
        if (change.newTransfer != null) trip.transfer = change.newTransfer;
        cancelOldHotelStay(trip);
    }

    private void cancelOldHotelStay(BookingState trip) {
        var change = trip.hotelChange;
        if (change.oldTransfer.confirmed()) {
            change.phase = ChangePhase.CANCELLING_OLD_TRANSFER;
            cancel(trip, OLD_TRANSFER, Cancellation.OLD_HOTEL_STAY, null);
        } else if (change.oldHotel.confirmed()) {
            change.phase = ChangePhase.CANCELLING_OLD_HOTEL;
            cancel(trip, OLD_HOTEL, Cancellation.OLD_HOTEL_STAY, null);
        } else {
            change.phase = ChangePhase.DONE;
            change.status = ChangeStatus.SUCCEEDED;
        }
    }

    private void cancelNewHotelStay(BookingState trip) {
        var change = trip.hotelChange;
        if (change.newTransfer != null && change.newTransfer.confirmed()) {
            change.phase = ChangePhase.CANCELLING_NEW_TRANSFER;
            cancel(trip, NEW_TRANSFER, Cancellation.NEW_HOTEL_STAY, null);
        } else if (change.newHotel.confirmed()) {
            change.phase = ChangePhase.CANCELLING_NEW_HOTEL;
            cancel(trip, NEW_HOTEL, Cancellation.NEW_HOTEL_STAY, null);
        } else {
            change.status = ChangeStatus.FAILED;
        }
    }

    private void book(BookingState trip, Slot slot) {
        enqueue(trip, new Pending(slot, trip.reservation(slot).key, CommandAction.BOOK, null, null));
    }

    private void cancel(BookingState trip, Slot slot, Cancellation reason, String error) {
        enqueue(trip, new Pending(slot, trip.reservation(slot).key, CommandAction.CANCEL, reason, error));
    }

    private void enqueue(BookingState trip, Pending command) {
        dispatch(trip, command);
        trip.pending.add(command);
    }

    private void dispatch(BookingState trip, Pending command) {
        command.attempts++;
        command.deadline = Instant.now().plus(command.action == CommandAction.BOOK
                ? properties.stepTimeout() : properties.compensationRetryAfter());
        Slot slot = command.slot;
        Reservation reservation = trip.reservation(slot);
        FlightOffer flight = slot == OUTBOUND ? trip.outboundOffer : slot == RETURN ? trip.returnOffer : null;
        var providerRequest = new CreateTripRequest(
                flight == null ? trip.origin : flight.origin(), flight == null ? trip.destination : flight.destination(),
                flight == null ? trip.departureDate : flight.date(), trip.returnDate,
                trip.guests, trip.insurance.key != null, trip.transfer.key != null);
        boolean relatedToHotel = slot.step == StepType.HOTEL || slot.step == StepType.TRANSFER;
        var stay = relatedToHotel ? trip.hotelStay : null;
        var details = new StepCommand.BookingDetails(reservation.offerId, flight == null ? null : slot.name(),
                relatedToHotel ? reservation.offerId : null, stay == null ? null : stay.checkInDate(),
                stay == null ? null : stay.checkOutDate());
        outbox.enqueue(Topics.commandTopic(slot.step), trip.orderId,
                new StepCommand(trip.orderId, slot.step, command.action, reservation.key,
                        reservation.bookingId, providerRequest, details));
    }

    private static String providerError(String reason, Slot slot, String fallback) {
        return reason == null || reason.isBlank() ? slot.step + " provider " + fallback : reason;
    }

    private static String appendReason(String current, String additional) {
        return current == null || current.equals(additional) ? additional : current + " | " + additional;
    }
}
