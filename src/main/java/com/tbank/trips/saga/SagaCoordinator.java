package com.tbank.trips.saga;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.StepType;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.messaging.CommandAction;
import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.outbox.Outbox;
import com.tbank.trips.repository.TripOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Slf4j
@Service
@Orchestrator
@RequiredArgsConstructor
public class SagaCoordinator {

    private static final List<StepType> ORDER =
            List.of(StepType.FLIGHT, StepType.HOTEL, StepType.INSURANCE, StepType.TRANSFER);

    private final TripOrderRepository repo;
    private final Outbox outbox;
    private final ObjectMapper objectMapper;
    private final SagaProperties props;

    // ---------- старт: заказ и первая команда в ОДНОЙ транзакции ----------
    @Transactional
    public TripOrder start(TripOrder order) {
        order = repo.saveAndFlush(order);      // unique(idempotency_key) сработает здесь
        bookNext(order);
        return order;
    }

    // ---------- ответы провайдеров ----------
    @Transactional
    public void onReply(StepReply r) {
        TripOrder o = repo.findById(r.orderId()).orElse(null);
        if (o == null) { log.warn("Reply for unknown order {}", r.orderId()); return; }
        if (r.action() == CommandAction.BOOK) onBookReply(o, r); else onCancelReply(o, r);
    }

    private void onBookReply(TripOrder o, StepReply r) {
        if (o.getStatus() != TripStatus.IN_PROGRESS) return;
        StepType step = r.step();
        // дубликаты и запоздавшие ответы (другой ключ брони) игнорируем
        if (o.statusOf(step) != StepStatus.PENDING || !bookingKey(o, step).equals(r.bookingKey())) return;

        if (r.success()) {
            o.markStep(step, StepStatus.SUCCESS);
            o.bindBooking(step, r.bookingId());
            if (step == StepType.HOTEL && o.getHotelAttempt() == 1)
                log.info("Alternative hotel confirmed for {}: {}", o.getId(), r.bookingId());
            bookNext(o);
        } else {
            onStepFailed(o, step, r.error());
        }
    }

    private void onCancelReply(TripOrder o, StepReply r) {
        if (o.getStatus() != TripStatus.COMPENSATING) return;
        StepType step = r.step();
        if (o.statusOf(step) != StepStatus.SUCCESS || !bookingKey(o, step).equals(r.bookingKey())) return;

        if (r.success()) {
            o.markStep(step, StepStatus.CANCELLED);
            log.info("[COMPENSATE] {} cancelled {}", step, o.bookingIdOf(step));
            compensateNext(o);
        } else {
            log.error("[COMPENSATE] {} cancel failed for {}: {}", step, o.bookingIdOf(step), r.error());
            // updatedAt не трогаем: планировщик повторит через compensation-retry-after
        }
    }

    // ---------- переходы ----------
    private void bookNext(TripOrder o) {
        ORDER.stream().filter(s -> o.statusOf(s) == StepStatus.PENDING).findFirst()
                .ifPresentOrElse(s -> send(o, s, CommandAction.BOOK, null),
                        () -> o.setStatus(TripStatus.COMPLETED));
        touch(o);
    }

    private void onStepFailed(TripOrder o, StepType step, String reason) {
        // «надгробие»: если провайдер забронирует с опозданием, он тут же отменит по ключу
        send(o, step, CommandAction.CANCEL, null);

        if (step == StepType.HOTEL && o.getHotelAttempt() == 0) {
            log.info("Primary hotel failed for {} ({}), searching alternative hotel", o.getId(), reason);
            o.setHotelAttempt(1);
            send(o, step, CommandAction.BOOK, null);       // ключ теперь ":hotel-alt"
            touch(o);
            return;
        }
        o.markStep(step, StepStatus.FAILED);
        o.setFailureReason(reason);
        o.setStatus(TripStatus.COMPENSATING);              // если компенсировать нечего — сразу станет FAILED
        compensateNext(o);
    }

    /** Строго в обратном порядке: transfer → insurance → hotel → flight. */
    private void compensateNext(TripOrder o) {
        lastSuccess(o).ifPresentOrElse(
                s -> send(o, s, CommandAction.CANCEL, o.bookingIdOf(s)),
                () -> o.setStatus(TripStatus.FAILED));
        touch(o);
    }

    private Optional<StepType> lastSuccess(TripOrder o) {
        for (int i = ORDER.size() - 1; i >= 0; i--) {
            StepType s = ORDER.get(i);
            if (o.statusOf(s) == StepStatus.SUCCESS && o.bookingIdOf(s) != null) return Optional.of(s);
        }
        return Optional.empty();
    }

    // ---------- вызывается из TripService.cancel и планировщика ----------
    @Transactional
    public void startCompensation(String id) {         // после атомарного COMPLETED -> COMPENSATING
        repo.findById(id).ifPresent(this::compensateNext);
    }

    @Transactional
    public void onTimeout(String id) {
        TripOrder o = repo.findById(id).orElse(null);
        if (o == null || o.getStatus() != TripStatus.IN_PROGRESS
                || o.getUpdatedAt().isAfter(Instant.now().minus(props.stepTimeout()))) return;
        ORDER.stream().filter(s -> o.statusOf(s) == StepStatus.PENDING).findFirst()
                .ifPresent(s -> onStepFailed(o, s, s + " provider timed out"));
    }

    @Transactional
    public void retryCompensation(String id) {
        TripOrder o = repo.findById(id).orElse(null);
        if (o == null || o.getStatus() != TripStatus.COMPENSATING
                || o.getUpdatedAt().isAfter(Instant.now().minus(props.compensationRetryAfter()))) return;

        int attempts = o.getCompensationAttempts() + 1;
        o.setCompensationAttempts(attempts);
        if (attempts >= props.maxCompensationAttempts()) {
            o.setStatus(TripStatus.COMPENSATION_FAILED);
            o.setFailureReason(appendReason(o.getFailureReason(), "Compensation incomplete, attempt " + attempts));
            touch(o);
            log.error("MANUAL REVIEW REQUIRED: order {}", o.getId());   // повесьте алерт
        } else {
            compensateNext(o);                         // переотправим CANCEL последнего SUCCESS-шага
        }
    }

    // ---------- helpers ----------
    private void send(TripOrder o, StepType s, CommandAction a, String bookingId) {
        outbox.enqueue(Topics.commandTopic(s), o.getId(),
                new StepCommand(o.getId(), s, a, bookingKey(o, s), bookingId, readRequest(o)));
    }

    static String bookingKey(TripOrder o, StepType s) {
        String suffix = (s == StepType.HOTEL && o.getHotelAttempt() == 1)
                ? "hotel-alt" : s.name().toLowerCase(Locale.ROOT);
        return o.getId() + ":" + suffix;
    }

    private CreateTripRequest readRequest(TripOrder o) {
        try { return objectMapper.readValue(o.getRequestJson(), CreateTripRequest.class); }
        catch (JacksonException e) { throw new IllegalStateException("Cannot deserialize request for " + o.getId(), e); }
    }

    private static void touch(TripOrder o) { o.setUpdatedAt(Instant.now()); }

    private static String appendReason(String cur, String add) {
        if (cur == null || cur.isBlank()) return add;
        return cur.contains(add) ? cur : cur + " | " + add;
    }
}