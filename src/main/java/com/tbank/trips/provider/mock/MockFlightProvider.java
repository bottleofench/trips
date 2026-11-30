package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.FlightProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
public class MockFlightProvider implements FlightProvider {

    private final AtomicBoolean failNext = new AtomicBoolean(false);
    private final Map<String, BookingResult> active = new ConcurrentHashMap<>();

    @Override
    public BookingResult book(CreateTripRequest r) {
        if (failNext.compareAndSet(true, false)) {
            log.warn("[FLIGHT] simulated failure");
            return BookingResult.fail("Flight provider unavailable");
        }
        String id = "FL-" + UUID.randomUUID();
        active.put(id, BookingResult.ok(id));
        log.info("[FLIGHT] booked {}", id);
        return BookingResult.ok(id);
    }

    @Override
    public void cancel(String bookingId) {
        active.remove(bookingId);
        log.info("[FLIGHT] cancelled {}", bookingId);
    }

    public void failNext() { failNext.set(true); }
}