package com.tbank.trips.provider.kafka;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.dto.BookingResult;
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

import java.util.HashMap;
import java.util.Map;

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
    private final ProviderReservations reservations;

    private record SimulationTarget(StepType step, String direction) {}

    private final Map<SimulationTarget, Integer> bookFailures = new HashMap<>();
    private final Map<SimulationTarget, Integer> cancelFailures = new HashMap<>();
    private final Map<SimulationTarget, Integer> bookHangs = new HashMap<>();

    @KafkaListener(topics = {Topics.FLIGHT, Topics.HOTEL, Topics.INSURANCE, Topics.TRANSFER},
            groupId = "providers")
    public void onCommand(String payload) {
        StepCommand command = objectMapper.readValue(payload, StepCommand.class);
        if (!StepCommand.isV2BookingKey(command.bookingKey())) return;

        StepReply reply = reservations.handle(command, () -> book(command),
                id -> cancelProvider(command.step(), id), () -> take(cancelFailures, command));
        if (reply != null) {
            kafka.send(Topics.REPLIES, command.orderId(), objectMapper.writeValueAsString(reply)).join();
        }
    }

    private BookingResult book(StepCommand command) {
        if (shouldHang(command)) return null;
        StepCommand.BookingDetails details = command.booking();
        String direction = details == null ? null : details.direction();
        if (take(bookFailures, command)) {
            log.warn("[{}] simulated failure for key={}", command.step(), command.bookingKey());
            return BookingResult.fail(switch (command.step()) {
                case FLIGHT -> "Flight provider unavailable";
                case HOTEL -> "Hotel provider unavailable";
                case INSURANCE -> "Insurance provider unavailable";
                case TRANSFER -> "Transfer provider unavailable";
            });
        }
        log.info("[{}] booking offer={} hotel={} direction={} key={}", command.step(),
                details == null ? null : details.offerId(), details == null ? null : details.hotelId(),
                direction, command.bookingKey());
        return bookProvider(command);
    }

    private BookingResult bookProvider(StepCommand command) {
        return switch (command.step()) {
            case FLIGHT -> flight.book(command.bookingKey());
            case HOTEL -> hotel.book(command.bookingKey());
            case INSURANCE -> insurance.book(command.bookingKey());
            case TRANSFER -> transfer.book(command.bookingKey());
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
        if (!take(bookHangs, command)) return false;
        log.warn("[{}] SIMULATED HANG key={}", command.step(), command.bookingKey());
        return true;
    }

    public synchronized void reset() {
        bookFailures.clear();
        cancelFailures.clear();
        bookHangs.clear();
    }

    public synchronized void clearSimulation(StepType step, String direction) {
        var target = new SimulationTarget(step, direction);
        bookFailures.remove(target);
        cancelFailures.remove(target);
        bookHangs.remove(target);
    }

    public synchronized boolean hasPendingSimulation(StepType step, String direction) {
        var target = new SimulationTarget(step, direction);
        return bookFailures.containsKey(target) || cancelFailures.containsKey(target) || bookHangs.containsKey(target);
    }

    public void failBook(StepType step, String direction, int count) {
        addFailures(bookFailures, new SimulationTarget(step, direction), count);
    }

    public void failCancel(StepType step, String direction, int count) {
        addFailures(cancelFailures, new SimulationTarget(step, direction), count);
    }

    public void hangBook(StepType step, String direction, int count) {
        addFailures(bookHangs, new SimulationTarget(step, direction), count);
    }

    private synchronized void addFailures(Map<SimulationTarget, Integer> counts, SimulationTarget target, int count) {
        if (count < 1) {
            throw new IllegalArgumentException("Число попыток должно быть больше нуля.");
        }
        counts.merge(target, count, (pending, added) -> {
            if (pending > Integer.MAX_VALUE - added) {
                throw new IllegalArgumentException("Слишком много попыток уже запланировано.");
            }
            return pending + added;
        });
    }

    private synchronized boolean take(Map<SimulationTarget, Integer> counts, StepCommand command) {
        StepType step = command.step();
        if (step == StepType.FLIGHT && command.booking() != null && command.booking().direction() != null
                && consume(counts, new SimulationTarget(step, command.booking().direction()))) {
            return true;
        }
        return consume(counts, new SimulationTarget(step, null));
    }

    private static boolean consume(Map<SimulationTarget, Integer> counts, SimulationTarget target) {
        Integer remaining = counts.get(target);
        if (remaining == null) return false;
        if (remaining == 1) {
            counts.remove(target);
        } else {
            counts.put(target, remaining - 1);
        }
        return true;
    }
}
