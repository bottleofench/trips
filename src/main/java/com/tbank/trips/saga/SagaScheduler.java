package com.tbank.trips.saga;

import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.repository.TripOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

// saga/SagaScheduler.java
@Slf4j @Component @Orchestrator @RequiredArgsConstructor
public class SagaScheduler {
    private final TripOrderRepository repo;
    private final SagaCoordinator saga;
    private final SagaProperties props;

    @Scheduled(fixedDelayString = "${saga.scan-ms:5000}")
    public void scan() {
        Instant now = Instant.now();
        repo.findByStatusAndUpdatedAtBefore(TripStatus.IN_PROGRESS, now.minus(props.stepTimeout()))
                .forEach(o -> safely(() -> saga.onTimeout(o.getId())));
        repo.findByStatusAndUpdatedAtBefore(TripStatus.COMPENSATING, now.minus(props.compensationRetryAfter()))
                .forEach(o -> safely(() -> saga.retryCompensation(o.getId())));
    }

    private void safely(Runnable r) {
        try { r.run(); }
        catch (ObjectOptimisticLockingFailureException e) { log.debug("Concurrent update, skipping"); }
    }
}