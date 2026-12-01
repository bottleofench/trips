package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.HotelProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Component
@Profile({"providers", "embedded"})
public class MockHotelProvider implements HotelProvider {

    private final AtomicInteger failCount = new AtomicInteger(0);
    private final Map<String, BookingResult> byIdemKey = new ConcurrentHashMap<>();
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    @Override
    public BookingResult book(CreateTripRequest r, String idempotencyKey) {
        if (shouldFail()) {
            log.warn("[HOTEL] simulated failure for key={}", idempotencyKey);
            return BookingResult.fail("Hotel provider unavailable");
        }
        return byIdemKey.computeIfAbsent(idempotencyKey, k -> {
            String id = "HO-" + UUID.randomUUID();
            active.add(id);
            log.info("[HOTEL] booked {} for key={}", id, k);
            return BookingResult.ok(id);
        });
    }

    @Override
    public void cancel(String bookingId) {
        if (bookingId != null && active.remove(bookingId)) {
            log.info("[HOTEL] cancelled {}", bookingId);
        }
    }

    public void failNext() {
        failCount.incrementAndGet();
    }

    public void reset() {
        failCount.set(0);
        byIdemKey.clear();
        active.clear();
    }

    private boolean shouldFail() {
        while (true) {
            int current = failCount.get();
            if (current <= 0) {
                return false;
            }
            if (failCount.compareAndSet(current, current - 1)) {
                return true;
            }
        }
    }
}