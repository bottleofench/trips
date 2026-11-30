package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.InsuranceProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
public class MockInsuranceProvider implements InsuranceProvider {

    private final AtomicBoolean failNext = new AtomicBoolean(false);
    private final Map<String, BookingResult> active = new ConcurrentHashMap<>();

    @Override
    public BookingResult book(CreateTripRequest r) {
        if (failNext.compareAndSet(true, false)) {
            log.warn("[INSURANCE] simulated failure");
            return BookingResult.fail("Insurance provider unavailable");
        }
        String id = "IN-" + UUID.randomUUID();
        active.put(id, BookingResult.ok(id));
        log.info("[INSURANCE] booked {}", id);
        return BookingResult.ok(id);
    }

    @Override
    public void cancel(String bookingId) {
        active.remove(bookingId);
        log.info("[INSURANCE] cancelled {}", bookingId);
    }

    public void failNext() { failNext.set(true); }
}