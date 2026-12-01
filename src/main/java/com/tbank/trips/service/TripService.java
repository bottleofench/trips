package com.tbank.trips.service;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.exception.InvalidOrderStateException;
import com.tbank.trips.exception.OrderNotFoundException;
import com.tbank.trips.repository.TripOrderRepository;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.saga.SagaCoordinator;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

@Slf4j
@Service
@Orchestrator
@RequiredArgsConstructor
public class TripService {          // намеренно без @Transactional

    private final TripOrderRepository repo;
    private final SagaCoordinator saga;
    private final ObjectMapper objectMapper;

    public TripOrder createTrip(CreateTripRequest req, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank())
            throw new IllegalArgumentException("Idempotency-Key header is required");
        if (req == null) throw new IllegalArgumentException("Request body is required");
        req.validate();

        Optional<TripOrder> existing = repo.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Idempotency hit: key={} orderId={} status={}",
                    idempotencyKey, existing.get().getId(), existing.get().getStatus());
            return existing.get();
        }
        try {
            return saga.start(buildInitialOrder(req, idempotencyKey));   // заказ + 1-я команда в одной tx
        } catch (DataIntegrityViolationException e) {
            log.info("Idempotency race for key={}, re-fetching winner", idempotencyKey);
            return repo.findByIdempotencyKey(idempotencyKey).orElseThrow(() ->
                    new IllegalStateException("Lost idempotency race and cannot find winner", e));
        }
    }

    public TripOrder cancel(String id) {
        TripOrder o = repo.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
        if (o.getStatus() == TripStatus.COMPENSATING || o.getStatus() == TripStatus.FAILED) return o;

        if (repo.transition(id, TripStatus.COMPLETED, TripStatus.COMPENSATING, Instant.now()) == 0) {
            TripStatus current = repo.findById(id).map(TripOrder::getStatus).orElse(null);
            throw new InvalidOrderStateException(id, current);
        }
        saga.startCompensation(id);        // упадём здесь — подхватит SagaScheduler
        return repo.findById(id).orElseThrow();
    }

    public Optional<TripOrder> findById(String id) { return repo.findById(id); }
    public Optional<TripOrder> findByIdempotencyKey(String key) { return repo.findByIdempotencyKey(key); }
    public List<TripOrder> findAll() { return repo.findAll(); }

    private TripOrder buildInitialOrder(CreateTripRequest req, String idempotencyKey) {
        TripOrder order = new TripOrder();
        order.setId(UUID.randomUUID().toString());
        order.setIdempotencyKey(idempotencyKey);
        order.setStatus(TripStatus.IN_PROGRESS);
        order.setFlightStatus(StepStatus.PENDING);
        order.setHotelStatus(StepStatus.PENDING);
        order.setInsuranceStatus(req.withInsurance() ? StepStatus.PENDING : StepStatus.CANCELLED);
        order.setTransferStatus(req.withTransfer() ? StepStatus.PENDING : StepStatus.CANCELLED);
        Instant now = Instant.now();
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        try {
            order.setRequestJson(objectMapper.writeValueAsString(req));
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialize request", e);
        }
        return order;
    }
}