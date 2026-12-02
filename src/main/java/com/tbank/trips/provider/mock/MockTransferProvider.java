package com.tbank.trips.provider.mock;

import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.provider.TransferProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@Profile({"providers", "embedded"})
public class MockTransferProvider implements TransferProvider {

    private final Map<String, BookingResult> byIdemKey = new ConcurrentHashMap<>();
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    @Override
    public BookingResult book(String idempotencyKey) {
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

    public void reset() {
        byIdemKey.clear();
        active.clear();
    }
}
