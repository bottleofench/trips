package com.tbank.trips.provider.kafka;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.messaging.CommandAction;
import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.messaging.StepReply;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

@Service
@Profile({"providers", "embedded"})
class V2ProviderReservations {
    private final ProviderReservationRepository reservations;
    private final TransactionTemplate transaction;

    V2ProviderReservations(ProviderReservationRepository reservations, PlatformTransactionManager manager) {
        this.reservations = reservations;
        this.transaction = new TransactionTemplate(manager);
    }

    StepReply handle(StepCommand command, Supplier<BookingResult> book, Consumer<String> cancel,
                     BooleanSupplier cancelFailure) {
        Supplier<StepReply> process = () -> {
            var reservation = reservations.lockByKey(command.bookingKey())
                    .orElseGet(() -> reservations.saveAndFlush(new ProviderReservation(command)));
            if (!reservation.orderId.equals(command.orderId()) || reservation.step != command.step()) {
                throw new IllegalArgumentException("Booking key does not belong to this provider command");
            }
            return command.action() == CommandAction.BOOK
                    ? book(command, reservation, book)
                    : cancel(command, reservation, cancel, cancelFailure);
        };
        try {
            return transaction.execute(ignored -> process.get());
        } catch (DataIntegrityViolationException race) {
            // A simultaneous delivery can claim a previously unobserved provider key.
            reservations.findById(command.bookingKey()).orElseThrow(() -> race);
            return transaction.execute(ignored -> process.get());
        }
    }

    private static StepReply book(StepCommand command, ProviderReservation reservation, Supplier<BookingResult> book) {
        if (reservation.cancelled) return reply(command, false, null, "Booking key was cancelled");
        if (reservation.booked == null) {
            BookingResult result = book.get();
            if (result == null) return null;
            reservation.booked = result.success();
            reservation.bookingId = result.bookingId();
            reservation.error = result.error();
        }
        return reply(command, reservation.booked, reservation.bookingId, reservation.error);
    }

    private static StepReply cancel(StepCommand command, ProviderReservation reservation, Consumer<String> cancel,
                                    BooleanSupplier cancelFailure) {
        if (!reservation.cancelled) {
            String bookingId = reservation.bookingId != null ? reservation.bookingId : command.bookingId();
            if (bookingId != null) {
                if (cancelFailure.getAsBoolean()) return reply(command, false, null, "simulated cancel failure");
                cancel.accept(bookingId);
            }
            reservation.cancelled = true;
        }
        return reply(command, true, null, null);
    }

    private static StepReply reply(StepCommand command, boolean success, String bookingId, String error) {
        return new StepReply(command.orderId(), command.step(), command.action(), command.bookingKey(),
                success, bookingId, error);
    }
}
