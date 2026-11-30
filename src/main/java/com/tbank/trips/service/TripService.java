package com.tbank.trips.service;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.exception.InvalidOrderStateException;
import com.tbank.trips.exception.OrderNotFoundException;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.HotelProvider;
import com.tbank.trips.provider.InsuranceProvider;
import com.tbank.trips.provider.TransferProvider;
import com.tbank.trips.repository.TripOrderRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class TripService {

    private static final Duration PROVIDER_TIMEOUT = Duration.ofSeconds(3);

    private static final int MAX_COMPENSATION_ATTEMPTS = 5;

    private final TripOrderRepository repo;
    private final FlightProvider flightProvider;
    private final HotelProvider hotelProvider;
    private final InsuranceProvider insuranceProvider;
    private final TransferProvider transferProvider;
    private final ObjectMapper objectMapper;

    private final ExecutorService providerExecutor = Executors.newCachedThreadPool();
    private final ExecutorService recoveryExecutor = Executors.newSingleThreadExecutor();

    // ================= PUBLIC API =================

    public TripOrder createTrip(CreateTripRequest req, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        if (req == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        req.validate();

        Optional<TripOrder> existing = repo.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Idempotency hit: key={} orderId={} status={}",
                    idempotencyKey, existing.get().getId(), existing.get().getStatus());
            return existing.get();
        }

        TripOrder order = buildInitialOrder(req, idempotencyKey);
        try {
            order = repo.saveAndFlush(order);
        } catch (DataIntegrityViolationException e) {
            log.info("Idempotency race for key={}, re-fetching winner", idempotencyKey);
            return repo.findByIdempotencyKey(idempotencyKey)
                    .orElseThrow(() -> new IllegalStateException(
                            "Lost idempotency race and cannot find winner", e));
        }

        return runSaga(order);
    }

    public Optional<TripOrder> findById(String id) {
        return repo.findById(id);
    }

    public Optional<TripOrder> findByIdempotencyKey(String key) {
        return repo.findByIdempotencyKey(key);
    }

    public List<TripOrder> findAll() {
        return repo.findAll();
    }

    // ================= SAGA =================

    private TripOrder runSaga(TripOrder order) {
        try {
            return doRunSaga(order);
        } catch (Exception e) {
            log.error("Saga {} crashed unexpectedly", order.getId(), e);
            return failWithCompensation(order, null, "Unexpected: " + e.getMessage());
        }
    }

    private TripOrder doRunSaga(TripOrder order) {
        CreateTripRequest req = readRequest(order);

        // ---- Шаг 1: авиабилет ----
        if (order.getFlightStatus() != StepStatus.SUCCESS) {
            String orderId = order.getId();
            BookingResult flight = bookSafely("FLIGHT",
                    () -> flightProvider.book(req, orderId + ":flight"));
            if (!flight.success()) {
                return failImmediately(order, Step.FLIGHT, flight.error());
            }
            order.setFlightBookingId(flight.bookingId());
            order.setFlightStatus(StepStatus.SUCCESS);
            order = save(order);
        }

        // ---- Шаг 2: гостиница (с подбором замены) ----
        if (order.getHotelStatus() != StepStatus.SUCCESS) {
            BookingResult hotel = bookHotelWithFallback(order, req);
            if (!hotel.success()) {
                return failWithCompensation(order, Step.HOTEL, hotel.error());
            }
            order.setHotelBookingId(hotel.bookingId());
            order.setHotelStatus(StepStatus.SUCCESS);
            order = save(order);
        }

        // ---- Шаг 3: страховка ----
        if (req.withInsurance() && order.getInsuranceStatus() != StepStatus.SUCCESS) {
            String orderId = order.getId();
            BookingResult ins = bookSafely("INSURANCE",
                    () -> insuranceProvider.book(req, orderId + ":insurance"));
            if (!ins.success()) {
                return failWithCompensation(order, Step.INSURANCE, ins.error());
            }
            order.setInsuranceBookingId(ins.bookingId());
            order.setInsuranceStatus(StepStatus.SUCCESS);
            order = save(order);
        }

        // ---- Шаг 4: трансфер ----
        if (req.withTransfer() && order.getTransferStatus() != StepStatus.SUCCESS) {
            String orderId = order.getId();
            BookingResult tr = bookSafely("TRANSFER",
                    () -> transferProvider.book(req, orderId + ":transfer"));
            if (!tr.success()) {
                return failWithCompensation(order, Step.TRANSFER, tr.error());
            }
            order.setTransferBookingId(tr.bookingId());
            order.setTransferStatus(StepStatus.SUCCESS);
            order = save(order);
        }

        order.setStatus(TripStatus.COMPLETED);
        return save(order);
    }

    private BookingResult bookHotelWithFallback(TripOrder order, CreateTripRequest req) {
        String orderId = order.getId();
        BookingResult primary = bookSafely("HOTEL",
                () -> hotelProvider.book(req, orderId + ":hotel"));
        if (primary.success()) {
            return primary;
        }

        log.info("Primary hotel failed for {} ({}), searching alternative hotel",
                orderId, primary.error());
        BookingResult alternative = bookSafely("HOTEL-ALT",
                () -> hotelProvider.book(req, orderId + ":hotel-alt"));
        if (alternative.success()) {
            log.info("Alternative hotel confirmed for {}: {}", orderId, alternative.bookingId());
        }
        return alternative;
    }

    private TripOrder failImmediately(TripOrder order, Step failedStep, String reason) {
        markStepFailed(order, failedStep);
        order.setStatus(TripStatus.FAILED);
        order.setFailureReason(reason);
        return save(order);
    }

    private TripOrder failWithCompensation(TripOrder order, Step failedStep, String reason) {
        if (failedStep != null) {
            markStepFailed(order, failedStep);
        }
        order.setFailureReason(reason);
        order.setStatus(TripStatus.COMPENSATING);
        order = save(order);

        return finalizeCompensation(order);
    }

    private TripOrder finalizeCompensation(TripOrder order) {
        if (compensateAll(order)) {
            order.setStatus(TripStatus.FAILED);
        } else {
            int attempts = order.getCompensationAttempts() + 1;
            order.setCompensationAttempts(attempts);
            order.setStatus(attempts >= MAX_COMPENSATION_ATTEMPTS
                    ? TripStatus.COMPENSATION_FAILED : TripStatus.COMPENSATING);
            order.setFailureReason(appendReason(order.getFailureReason(),
                    "Compensation incomplete, attempt " + attempts));
            if (attempts >= MAX_COMPENSATION_ATTEMPTS) {
                log.error("MANUAL REVIEW REQUIRED: order {}", order.getId());  // повесьте алерт
            }
        }
        return save(order);
    }

    @Scheduled(fixedDelay = 30_000)
    public void retryCompensations() {
        Instant stale = Instant.now().minusSeconds(30);
        repo.findByStatusAndUpdatedAtBefore(TripStatus.COMPENSATING, stale)
                .forEach(this::finalizeCompensation);
    }

    private void markStepFailed(TripOrder order, Step step) {
        switch (step) {
            case FLIGHT    -> order.setFlightStatus(StepStatus.FAILED);
            case HOTEL     -> order.setHotelStatus(StepStatus.FAILED);
            case INSURANCE -> order.setInsuranceStatus(StepStatus.FAILED);
            case TRANSFER  -> order.setTransferStatus(StepStatus.FAILED);
        }
    }

    public TripOrder cancel(String id) {
        TripOrder o = repo.findById(id).orElseThrow(() -> new OrderNotFoundException(id));

        if (o.getStatus() == TripStatus.COMPENSATING || o.getStatus() == TripStatus.FAILED) {
            return o;                                   // уже отменяется/отменён: идемпотентно
        }
        if (repo.transition(id, TripStatus.COMPLETED, TripStatus.COMPENSATING, Instant.now()) == 0) {
            TripStatus current = repo.findById(id).map(TripOrder::getStatus).orElse(null);
            throw new InvalidOrderStateException(id, current);
        }
        return finalizeCompensation(repo.findById(id).orElseThrow());
    }

    // ================= COMPENSATION =================

    private boolean compensateAll(TripOrder order) {
        boolean allOk = true;
        // Обратный порядок — сначала последние подтверждённые шаги
        if (order.getTransferBookingId() != null && order.getTransferStatus() == StepStatus.SUCCESS) {
            allOk &= compensateTransfer(order);
        }
        if (order.getInsuranceBookingId() != null && order.getInsuranceStatus() == StepStatus.SUCCESS) {
            allOk &= compensateInsurance(order);
        }
        if (order.getHotelBookingId() != null && order.getHotelStatus() == StepStatus.SUCCESS) {
            allOk &= compensateHotel(order);
        }
        if (order.getFlightBookingId() != null && order.getFlightStatus() == StepStatus.SUCCESS) {
            allOk &= compensateFlight(order);
        }
        return allOk;
    }

    private boolean compensateFlight(TripOrder order) {
        String bookingId = order.getFlightBookingId();
        try {
            runWithTimeout(() -> { flightProvider.cancel(bookingId); return null; });
            order.setFlightStatus(StepStatus.CANCELLED);
            save(order);
            log.info("[COMPENSATE] flight cancelled {}", bookingId);
            return true;
        } catch (Exception e) {
            log.error("[COMPENSATE] flight cancel failed for {}", bookingId, e);
            return false;
        }
    }

    private boolean compensateHotel(TripOrder order) {
        String bookingId = order.getHotelBookingId();
        try {
            runWithTimeout(() -> { hotelProvider.cancel(bookingId); return null; });
            order.setHotelStatus(StepStatus.CANCELLED);
            save(order);
            log.info("[COMPENSATE] hotel cancelled {}", bookingId);
            return true;
        } catch (Exception e) {
            log.error("[COMPENSATE] hotel cancel failed for {}", bookingId, e);
            return false;
        }
    }

    private boolean compensateInsurance(TripOrder order) {
        String bookingId = order.getInsuranceBookingId();
        try {
            runWithTimeout(() -> { insuranceProvider.cancel(bookingId); return null; });
            order.setInsuranceStatus(StepStatus.CANCELLED);
            save(order);
            log.info("[COMPENSATE] insurance cancelled {}", bookingId);
            return true;
        } catch (Exception e) {
            log.error("[COMPENSATE] insurance cancel failed for {}", bookingId, e);
            return false;
        }
    }

    private boolean compensateTransfer(TripOrder order) {
        String bookingId = order.getTransferBookingId();
        try {
            runWithTimeout(() -> { transferProvider.cancel(bookingId); return null; });
            order.setTransferStatus(StepStatus.CANCELLED);
            save(order);
            log.info("[COMPENSATE] transfer cancelled {}", bookingId);
            return true;
        } catch (Exception e) {
            log.error("[COMPENSATE] transfer cancel failed for {}", bookingId, e);
            return false;
        }
    }

    // ================= RECOVERY ON STARTUP =================

    @EventListener(ApplicationReadyEvent.class)
    public void triggerRecoveryOnStartup() {
        recoveryExecutor.submit(this::recoverOnStartup);
    }

    public void recoverOnStartup() {
        List<TripOrder> unfinished = repo.findByStatusIn(
                List.of(TripStatus.IN_PROGRESS, TripStatus.COMPENSATING));
        if (unfinished.isEmpty()) {
            log.info("Recovery: no unfinished orders");
            return;
        }
        log.info("Recovery: {} unfinished order(s) to process", unfinished.size());
        for (TripOrder order : unfinished) {
            try {
                if (order.getStatus() == TripStatus.COMPENSATING) {
                    log.info("Recovery: completing compensation for {}", order.getId());
                    finalizeCompensation(order);
                } else {
                    log.info("Recovery: resuming saga for {}", order.getId());
                    runSaga(order);
                }
            } catch (Exception e) {
                log.error("Recovery failed for order {}", order.getId(), e);
                order.setFailureReason(appendReason(
                        order.getFailureReason(),
                        "Recovery failed: " + e.getMessage()
                ));
                save(order);
            }
        }
    }

    // ================= HELPERS =================

    private BookingResult bookSafely(String tag, Callable<BookingResult> task) {
        try {
            BookingResult r = runWithTimeout(task);
            return r != null ? r : BookingResult.fail(tag + " returned null");
        } catch (TimeoutException e) {
            log.error("[{}] provider timed out", tag);
            return BookingResult.fail(tag + " provider timed out");
        } catch (Exception e) {
            log.error("[{}] provider error", tag, e);
            return BookingResult.fail(tag + " error: " + e.getMessage());
        }
    }

    private <T> T runWithTimeout(Callable<T> task) throws Exception {
        Future<T> future = providerExecutor.submit(task);
        try {
            return future.get(PROVIDER_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw e;
        }
    }

    private TripOrder save(TripOrder order) {
        order.setUpdatedAt(Instant.now());
        return repo.save(order);
    }

    private String appendReason(String current, String addition) {
        if (current == null || current.isBlank()) {
            return addition;
        }
        if (current.contains(addition)) {
            return current;
        }
        return current + " | " + addition;
    }

    private TripOrder buildInitialOrder(CreateTripRequest req, String idempotencyKey) {
        TripOrder order = new TripOrder();
        order.setId(UUID.randomUUID().toString());
        order.setIdempotencyKey(idempotencyKey);
        order.setStatus(TripStatus.IN_PROGRESS);
        order.setFlightStatus(StepStatus.PENDING);
        order.setHotelStatus(StepStatus.PENDING);
        order.setInsuranceStatus(req.withInsurance() ? StepStatus.PENDING : StepStatus.CANCELLED);
        order.setTransferStatus(req.withTransfer()   ? StepStatus.PENDING : StepStatus.CANCELLED);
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

    private CreateTripRequest readRequest(TripOrder order) {
        try {
            return objectMapper.readValue(order.getRequestJson(), CreateTripRequest.class);
        } catch (JacksonException e) {
            throw new IllegalStateException(
                    "Cannot deserialize request for order " + order.getId(), e);
        }
    }

    @PreDestroy
    void shutdown() {
        recoveryExecutor.shutdownNow();
        providerExecutor.shutdownNow();
    }

    private enum Step { FLIGHT, HOTEL, INSURANCE, TRANSFER }
}