package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.TransferProvider;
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
public class MockTransferProvider implements TransferProvider {

    private final AtomicBoolean failNext = new AtomicBoolean(false);
    private final Map<String, BookingResult> byIdemKey = new ConcurrentHashMap<>();
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    @Override
    public BookingResult book(CreateTripRequest r, String idempotencyKey) {
        if (failNext.compareAndSet(true, false)) {
            log.warn("[TRANSFER] simulated failure for key={}", idempotencyKey);
            return BookingResult.fail("Transfer provider unavailable");
        }
        return byIdemKey.computeIfAbsent(idempotencyKey, k -> {
            String id = "TR-" + UUID.randomUUID();
            active.add(id);
            log.info("[TRANSFER] booked {} for key={}", id, k);
            return BookingResult.ok(id);
        });
    }

    @Override
    public void cancel(String bookingId) {
        if (bookingId != null && active.remove(bookingId)) {
            log.info("[TRANSFER] cancelled {}", bookingId);
        }
    }

    public void failNext() { failNext.set(true); }

    public void reset() {
        failNext.set(false);
        byIdemKey.clear();
        active.clear();
    }
}