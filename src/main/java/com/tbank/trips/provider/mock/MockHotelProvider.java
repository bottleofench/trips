package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.HotelProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
public class MockHotelProvider implements HotelProvider {

    private final AtomicBoolean failNext = new AtomicBoolean(false);
    private final Map<String, BookingResult> active = new ConcurrentHashMap<>();

    @Override
    public BookingResult book(CreateTripRequest r) {
        if (failNext.compareAndSet(true, false)) {
            log.warn("[HOTEL] simulated failure");
            return BookingResult.fail("Hotel provider unavailable");
        }
        String id = "HO-" + UUID.randomUUID();
        active.put(id, BookingResult.ok(id));
        log.info("[HOTEL] booked {}", id);
        return BookingResult.ok(id);
    }

    @Override
    public void cancel(String bookingId) {
        active.remove(bookingId);
        log.info("[HOTEL] cancelled {}", bookingId);
    }

    public void failNext() { failNext.set(true); }
}