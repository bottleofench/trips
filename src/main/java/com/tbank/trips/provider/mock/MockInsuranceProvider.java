package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.InsuranceProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@Profile({"providers", "embedded"})
public class MockInsuranceProvider implements InsuranceProvider {

    private final AtomicBoolean failNext = new AtomicBoolean(false);
    private final Map<String, BookingResult> byIdemKey = new ConcurrentHashMap<>();
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    @Override
    public BookingResult book(CreateTripRequest r, String idempotencyKey) {
        if (failNext.compareAndSet(true, false)) {
            log.warn("[INSURANCE] simulated failure for key={}", idempotencyKey);
            return BookingResult.fail("Insurance provider unavailable");
        }
        return byIdemKey.computeIfAbsent(idempotencyKey, k -> {
            String id = "IN-" + UUID.randomUUID();
            active.add(id);
            log.info("[INSURANCE] booked {} for key={}", id, k);
            return BookingResult.ok(id);
        });
    }

    @Override
    public void cancel(String bookingId) {
        if (bookingId != null && active.remove(bookingId)) {
            log.info("[INSURANCE] cancelled {}", bookingId);
        }
    }

    public void failNext() { failNext.set(true); }

    public void reset() {
        failNext.set(false);
        byIdemKey.clear();
        active.clear();
    }
}