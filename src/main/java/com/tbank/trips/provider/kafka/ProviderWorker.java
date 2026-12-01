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

// provider/kafka/ProviderWorker.java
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

    private final Map<String, String> keyToBookingId = new ConcurrentHashMap<>();
    private final Set<String> cancelledKeys = ConcurrentHashMap.newKeySet();   // «надгробия»
    private final Map<StepType, AtomicInteger> cancelFailures = new ConcurrentHashMap<>();
    private final Map<StepType, AtomicInteger> bookHangs = new ConcurrentHashMap<>();

    @KafkaListener(topics = {Topics.FLIGHT, Topics.HOTEL, Topics.INSURANCE, Topics.TRANSFER},
            groupId = "providers")
    public void onCommand(String payload) {
        StepCommand c = objectMapper.readValue(payload, StepCommand.class);

        if (c.action() == CommandAction.BOOK && take(bookHangs, c.step())) {
            log.warn("[{}] SIMULATED HANG key={}", c.step(), c.bookingKey());
            return;                                           // ответа не будет -> таймаут у оркестратора
        }
        StepReply reply = c.action() == CommandAction.BOOK ? book(c) : cancel(c);
        kafka.send(Topics.REPLIES, c.orderId(), objectMapper.writeValueAsString(reply));
    }

    private StepReply book(StepCommand c) {
        if (cancelledKeys.contains(c.bookingKey()))
            return new StepReply(c.orderId(), c.step(), c.action(), c.bookingKey(), false, null,
                    "booking key was cancelled");
        BookingResult r = switch (c.step()) {
            case FLIGHT -> flight.book(c.trip(), c.bookingKey());
            case HOTEL -> hotel.book(c.trip(), c.bookingKey());
            case INSURANCE -> insurance.book(c.trip(), c.bookingKey());
            case TRANSFER -> transfer.book(c.trip(), c.bookingKey());
        };
        if (r.success()) keyToBookingId.put(c.bookingKey(), r.bookingId());
        return new StepReply(c.orderId(), c.step(), c.action(), c.bookingKey(),
                r.success(), r.bookingId(), r.error());
    }

    public void reset() {
        keyToBookingId.clear();
        cancelledKeys.clear();
        cancelFailures.clear();
        bookHangs.clear();
    }

    private StepReply cancel(StepCommand c) {
        // сбой имитируем только для «настоящей» компенсации (есть bookingId), не для надгробий
        if (c.bookingId() != null && take(cancelFailures, c.step()))
            return new StepReply(c.orderId(), c.step(), c.action(), c.bookingKey(), false, null,
                    "simulated cancel failure");
        String id = c.bookingId() != null ? c.bookingId() : keyToBookingId.get(c.bookingKey());
        if (id != null) {
            switch (c.step()) {
                case FLIGHT -> flight.cancel(id);
                case HOTEL -> hotel.cancel(id);
                case INSURANCE -> insurance.cancel(id);
                case TRANSFER -> transfer.cancel(id);
            }
        }
        cancelledKeys.add(c.bookingKey());
        return new StepReply(c.orderId(), c.step(), c.action(), c.bookingKey(), true, null, null);
    }

    public void failCancel(StepType s, int n) { cancelFailures.computeIfAbsent(s, k -> new AtomicInteger()).addAndGet(n); }
    public void hangBook(StepType s, int n)   { bookHangs.computeIfAbsent(s, k -> new AtomicInteger()).addAndGet(n); }

    private static boolean take(Map<StepType, AtomicInteger> m, StepType s) {
        AtomicInteger n = m.get(s);
        if (n == null) return false;
        for (int v = n.get(); v > 0; v = n.get()) if (n.compareAndSet(v, v - 1)) return true;
        return false;
    }
}