package com.tbank.trips.provider.kafka;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.messaging.CommandAction;
import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.HotelProvider;
import com.tbank.trips.provider.InsuranceProvider;
import com.tbank.trips.provider.TransferProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Component
@Profile({"providers", "embedded"})
@RequiredArgsConstructor
public class ProviderWorker {

    private final FlightProvider flight;
    private final HotelProvider hotel;
    private final InsuranceProvider insurance;
    private final TransferProvider transfer;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final V2ProviderReservations v2Reservations;

    private final Map<String, String> keyToBookingId = new ConcurrentHashMap<>();
    private final Set<String> cancelledKeys = ConcurrentHashMap.newKeySet();
    private final Map<StepType, AtomicInteger> cancelFailures = new ConcurrentHashMap<>();
    private final Map<StepType, AtomicInteger> bookHangs = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> flightFailuresByDirection = new ConcurrentHashMap<>();

    @KafkaListener(topics = {Topics.FLIGHT, Topics.HOTEL, Topics.INSURANCE, Topics.TRANSFER},
            groupId = "providers")
    public void onCommand(String payload) {
        StepCommand command = objectMapper.readValue(payload, StepCommand.class);
        if (StepCommand.isV2BookingKey(command.bookingKey())) {
            StepReply reply = v2Reservations.handle(command, () -> bookV2(command),
                    id -> cancelProvider(command.step(), id), () -> take(cancelFailures, command.step()));
            if (reply != null) kafka.send(Topics.REPLIES, command.orderId(), objectMapper.writeValueAsString(reply)).join();
            return;
        }
        if (command.action() == CommandAction.BOOK && shouldHang(command)) return;
        StepReply reply = command.action() == CommandAction.BOOK ? bookLegacy(command) : cancelLegacy(command);
        kafka.send(Topics.REPLIES, command.orderId(), objectMapper.writeValueAsString(reply));
    }

    private BookingResult bookV2(StepCommand command) {
        if (shouldHang(command)) return null;
        StepCommand.BookingDetails details = command.booking();
        String direction = details == null ? null : details.direction();
        if (command.step() == StepType.FLIGHT && direction != null && take(flightFailuresByDirection, direction)) {
            return BookingResult.fail("Flight provider unavailable");
        }
        log.info("[{}] v2 booking offer={} hotel={} direction={} key={}", command.step(),
                details == null ? null : details.offerId(), details == null ? null : details.hotelId(),
                direction, command.bookingKey());
        return bookProvider(command);
    }

    private StepReply bookLegacy(StepCommand command) {
        if (cancelledKeys.contains(command.bookingKey())) {
            return new StepReply(command.orderId(), command.step(), command.action(), command.bookingKey(),
                    false, null, "booking key was cancelled");
        }
        BookingResult result = bookProvider(command);
        if (result.success()) keyToBookingId.put(command.bookingKey(), result.bookingId());
        return new StepReply(command.orderId(), command.step(), command.action(), command.bookingKey(),
                result.success(), result.bookingId(), result.error());
    }

    private StepReply cancelLegacy(StepCommand command) {
        if (command.bookingId() != null && take(cancelFailures, command.step())) {
            return new StepReply(command.orderId(), command.step(), command.action(), command.bookingKey(),
                    false, null, "simulated cancel failure");
        }
        String id = command.bookingId() != null ? command.bookingId() : keyToBookingId.get(command.bookingKey());
        if (id != null) cancelProvider(command.step(), id);
        cancelledKeys.add(command.bookingKey());
        return new StepReply(command.orderId(), command.step(), command.action(), command.bookingKey(), true, null, null);
    }

    private BookingResult bookProvider(StepCommand command) {
        return switch (command.step()) {
            case FLIGHT -> flight.book(command.trip(), command.bookingKey());
            case HOTEL -> hotel.book(command.trip(), command.bookingKey());
            case INSURANCE -> insurance.book(command.trip(), command.bookingKey());
            case TRANSFER -> transfer.book(command.trip(), command.bookingKey());
        };
    }

    private void cancelProvider(StepType step, String id) {
        switch (step) {
            case FLIGHT -> flight.cancel(id);
            case HOTEL -> hotel.cancel(id);
            case INSURANCE -> insurance.cancel(id);
            case TRANSFER -> transfer.cancel(id);
        }
    }

    private boolean shouldHang(StepCommand command) {
        if (!take(bookHangs, command.step())) return false;
        log.warn("[{}] SIMULATED HANG key={}", command.step(), command.bookingKey());
        return true;
    }

    public void reset() {
        keyToBookingId.clear();
        cancelledKeys.clear();
        cancelFailures.clear();
        bookHangs.clear();
        flightFailuresByDirection.clear();
    }

    public void failCancel(StepType step, int count) {
        cancelFailures.computeIfAbsent(step, ignored -> new AtomicInteger()).addAndGet(count);
    }

    public void hangBook(StepType step, int count) {
        bookHangs.computeIfAbsent(step, ignored -> new AtomicInteger()).addAndGet(count);
    }

    public void failFlight(String direction) {
        flightFailuresByDirection.computeIfAbsent(direction, ignored -> new AtomicInteger()).incrementAndGet();
    }

    private static <K> boolean take(Map<K, AtomicInteger> counts, K key) {
        AtomicInteger count = counts.get(key);
        if (count == null) return false;
        for (int remaining = count.get(); remaining > 0; remaining = count.get()) {
            if (count.compareAndSet(remaining, remaining - 1)) return true;
        }
        return false;
    }
}
