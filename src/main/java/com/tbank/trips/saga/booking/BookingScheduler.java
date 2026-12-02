package com.tbank.trips.saga.booking;

import com.tbank.trips.saga.Orchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Slf4j
@Component
@Orchestrator
@RequiredArgsConstructor
class BookingScheduler {
    private final BookingService booking;

    @Scheduled(fixedDelayString = "${saga.scan-ms:5000}")
    public void checkDeadlines() {
        Instant now = Instant.now();
        for (String id : booking.findDue(now)) {
            try {
                booking.processDue(id, now);
            } catch (RuntimeException e) {
                log.error("Could not process booking deadlines for {}", id, e);
            }
        }
    }
}
