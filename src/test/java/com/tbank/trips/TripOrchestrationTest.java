package com.tbank.trips;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.StepType;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.exception.InvalidOrderStateException;
import com.tbank.trips.exception.OrderNotFoundException;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.provider.kafka.ProviderWorker;
import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import com.tbank.trips.repository.OutboxRepository;
import com.tbank.trips.repository.TripOrderRepository;
import com.tbank.trips.service.TripService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * Интеграционный тест саги поверх Kafka.
 * Профиль "embedded": в одном контексте живут и оркестратор, и провайдеры (ProviderWorker + моки).
 * Таймауты сжаты, чтобы тесты на таймаут/ретраи шли секунды, а не минуты.
 */
@SpringBootTest(properties = {
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "saga.step-timeout=4s",
        "saga.compensation-retry-after=2s",
        "saga.max-compensation-attempts=3",
        "saga.scan-ms=500",
        "saga.outbox-poll-ms=100"
})
@ActiveProfiles("embedded")
@EmbeddedKafka(
        partitions = 3,
        bootstrapServersProperty = "spring.kafka.bootstrap-servers",
        topics = {Topics.FLIGHT, Topics.HOTEL, Topics.INSURANCE, Topics.TRANSFER, Topics.REPLIES, Topics.DLT})
@DirtiesContext
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TripOrchestrationTest {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired TripService tripService;
    @Autowired TripOrderRepository repo;
    @Autowired OutboxRepository outbox;
    @Autowired ObjectMapper objectMapper;

    @Autowired ProviderWorker worker;
    @Autowired MockFlightProvider flight;
    @Autowired MockHotelProvider hotel;
    @Autowired MockInsuranceProvider insurance;
    @Autowired MockTransferProvider transfer;

    /** Прогрев: первое назначение партиций консьюмерам может занять секунды и не должно ронять тесты по таймауту. */
    @BeforeAll
    void warmUp() {
        tripService.createTrip(fullRequest(false, false), "k-warmup");
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(200)).until(() -> {
            TripStatus s = repo.findByIdempotencyKey("k-warmup").orElseThrow().getStatus();
            return s == TripStatus.COMPLETED || s == TripStatus.FAILED;
        });
    }

    @BeforeEach
    void reset() {
        outbox.deleteAll();
        repo.deleteAll();
        flight.reset();
        hotel.reset();
        insurance.reset();
        transfer.reset();
        worker.reset();
    }

    // ================= helpers =================

    private CreateTripRequest fullRequest(boolean withIns, boolean withTr) {
        return new CreateTripRequest(
                "MOW", "LED",
                LocalDate.now().plusDays(7),
                LocalDate.now().plusDays(10),
                2, withIns, withTr);
    }

    /** Сага асинхронна: ждём нужного статуса заказа и возвращаем свежее состояние из БД. */
    private TripOrder awaitStatus(String key, TripStatus expected) {
        await().atMost(WAIT).pollInterval(Duration.ofMillis(200)).untilAsserted(() ->
                assertThat(repo.findByIdempotencyKey(key).orElseThrow().getStatus()).isEqualTo(expected));
        return repo.findByIdempotencyKey(key).orElseThrow();
    }

    private TripOrder createAndAwait(CreateTripRequest req, String key, TripStatus expected) {
        TripOrder created = tripService.createTrip(req, key);
        assertThat(created.getStatus()).isEqualTo(TripStatus.IN_PROGRESS);   // ответ возвращается сразу
        return awaitStatus(key, expected);
    }

    // ================= прямой путь =================

    @Test
    void happyPath_completesAllSteps() {
        TripOrder order = createAndAwait(fullRequest(true, true), "k-happy", TripStatus.COMPLETED);

        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getFlightBookingId()).startsWith("FL-");
        assertThat(order.getHotelBookingId()).startsWith("HO-");
        assertThat(order.getInsuranceBookingId()).startsWith("IN-");
        assertThat(order.getTransferBookingId()).startsWith("TR-");
        assertThat(order.getHotelAttempt()).isZero();
    }

    @Test
    void optionalSteps_areSkippedWhenNotRequested() {
        TripOrder order = createAndAwait(fullRequest(false, false), "k-opt", TripStatus.COMPLETED);

        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getInsuranceBookingId()).isNull();
        assertThat(order.getTransferBookingId()).isNull();
    }

    // ================= сбои и компенсации =================

    @Test
    void flightFailure_noCompensationNeeded() {
        flight.failNext();

        TripOrder order = createAndAwait(fullRequest(true, true), "k-flight-fail", TripStatus.FAILED);

        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getHotelBookingId()).isNull();
        assertThat(order.getFailureReason()).contains("Flight provider unavailable");
    }

    @Test
    void hotelFailure_bothAttemptsFail_flightIsCompensated() {
        hotel.failNext();
        hotel.failNext(); // замена тоже падает

        TripOrder order = createAndAwait(fullRequest(true, true), "k-hotel-fail", TripStatus.FAILED);

        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelBookingId()).isNull();
        assertThat(order.getHotelAttempt()).isEqualTo(1);   // альтернатива действительно пробовалась
    }

    @Test
    void hotelFailure_replacementSucceeds_orderCompletes() {
        hotel.failNext(); // только первая попытка падает, вторая — успех

        TripOrder order = createAndAwait(fullRequest(false, false), "k-hotel-replace", TripStatus.COMPLETED);

        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelBookingId()).isNotNull();
        assertThat(order.getHotelAttempt()).isEqualTo(1);
    }

    @Test
    void insuranceFailure_compensatesFlightAndHotel() {
        insurance.failNext();

        TripOrder order = createAndAwait(fullRequest(true, true), "k-ins-fail", TripStatus.FAILED);

        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.PENDING);
    }

    @Test
    void transferFailure_compensatesEverything() {
        transfer.failNext();

        TripOrder order = createAndAwait(fullRequest(true, true), "k-tr-fail", TripStatus.FAILED);

        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
    }

    // ================= идемпотентность =================

    @Test
    void idempotencyKey_returnsSameOrder() {
        CreateTripRequest req = fullRequest(false, false);
        TripOrder first = tripService.createTrip(req, "k-idem");
        TripOrder second = tripService.createTrip(req, "k-idem");

        assertThat(first.getId()).isEqualTo(second.getId());
        assertThat(repo.count()).isEqualTo(1);

        awaitStatus("k-idem", TripStatus.COMPLETED);
        // повтор после завершения возвращает тот же заказ, новых не появляется
        assertThat(tripService.createTrip(req, "k-idem").getId()).isEqualTo(first.getId());
        assertThat(repo.count()).isEqualTo(1);
    }

    // ================= таймауты (заменяют recovery при старте) =================

    @Test
    void hotelTimeout_fallsBackToAlternativeHotel() {
        worker.hangBook(StepType.HOTEL, 1);   // ответа от основного отеля не будет

        TripOrder order = createAndAwait(fullRequest(false, false), "k-hotel-hang", TripStatus.COMPLETED);

        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelAttempt()).isEqualTo(1);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.SUCCESS);
    }

    @Test
    void hotelTimeoutTwice_compensatesFlight() {
        worker.hangBook(StepType.HOTEL, 2);   // зависают и основной, и альтернативный

        TripOrder order = createAndAwait(fullRequest(false, false), "k-hotel-hang2", TripStatus.FAILED);

        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getFailureReason()).contains("timed out");
    }

    @Test
    void staleInProgressOrder_isFailedByScheduler() throws Exception {
        // Команда потерялась / провайдер молчит: заказ «застрял» на первом шаге давно
        TripOrder stuck = stuckOrder("k-stuck", TripStatus.IN_PROGRESS);
        stuck.setFlightStatus(StepStatus.PENDING);
        stuck.setHotelStatus(StepStatus.PENDING);
        repo.save(stuck);

        TripOrder order = awaitStatus("k-stuck", TripStatus.FAILED);

        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFailureReason()).contains("FLIGHT provider timed out");
    }

    @Test
    void staleCompensatingOrder_isCompletedByScheduler() throws Exception {
        // Бывший recovery_completesCompensation: полёт забронирован и не отменён
        TripOrder stuck = stuckOrder("k-comp", TripStatus.COMPENSATING);
        stuck.setFlightStatus(StepStatus.SUCCESS);
        stuck.setFlightBookingId("FL-stuck");
        stuck.setHotelStatus(StepStatus.FAILED);
        repo.save(stuck);

        TripOrder order = awaitStatus("k-comp", TripStatus.FAILED);

        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
    }

    // ================= ручная отмена =================

    @Test
    void cancelCompletedOrder_compensatesAllSteps_andIsIdempotent() {
        TripOrder done = createAndAwait(fullRequest(true, true), "k-cancel", TripStatus.COMPLETED);

        TripOrder cancelling = tripService.cancel(done.getId());
        assertThat(cancelling.getStatus()).isIn(TripStatus.COMPENSATING, TripStatus.FAILED);

        TripOrder order = awaitStatus("k-cancel", TripStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.CANCELLED);

        // повторная отмена: то же состояние, без исключений
        TripOrder again = tripService.cancel(done.getId());
        assertThat(again.getStatus()).isEqualTo(TripStatus.FAILED);
    }

    @Test
    void cancelUnknownOrder_throwsNotFound() {
        assertThatThrownBy(() -> tripService.cancel("no-such-id"))
                .isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    void cancelInProgressOrder_isRejected() {
        worker.hangBook(StepType.FLIGHT, 1);   // заказ гарантированно остаётся IN_PROGRESS на момент отмены
        TripOrder created = tripService.createTrip(fullRequest(false, false), "k-cancel-inprog");

        assertThatThrownBy(() -> tripService.cancel(created.getId()))
                .isInstanceOf(InvalidOrderStateException.class);
    }

    @Test
    void failedCancellation_isRetriedByScheduler() {
        TripOrder done = createAndAwait(fullRequest(true, true), "k-retry", TripStatus.COMPLETED);
        worker.failCancel(StepType.INSURANCE, 1);    // первая отмена страховки упадёт

        tripService.cancel(done.getId());

        TripOrder order = awaitStatus("k-retry", TripStatus.FAILED);
        assertThat(order.getCompensationAttempts()).isGreaterThanOrEqualTo(1);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
    }

    @Test
    void compensationAttemptsExhausted_requiresManualReview() {
        TripOrder done = createAndAwait(fullRequest(true, true), "k-exhaust", TripStatus.COMPLETED);
        worker.failCancel(StepType.TRANSFER, 100);   // трансфер не отменяется никогда

        tripService.cancel(done.getId());

        TripOrder order = awaitStatus("k-exhaust", TripStatus.COMPENSATION_FAILED);
        assertThat(order.getCompensationAttempts()).isEqualTo(3);
        // порядок откатов обратный: пока не отменён transfer, остальное нетронуто
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.SUCCESS);
    }

    // ================= fixtures =================

    /** Заказ в «подвешенном» состоянии: updatedAt минуту назад, значит старше любого таймаута. */
    private TripOrder stuckOrder(String key, TripStatus status) throws Exception {
        TripOrder o = new TripOrder();
        o.setId(UUID.randomUUID().toString());
        o.setIdempotencyKey(key);
        o.setStatus(status);
        o.setFlightStatus(StepStatus.PENDING);
        o.setHotelStatus(StepStatus.PENDING);
        o.setInsuranceStatus(StepStatus.CANCELLED);
        o.setTransferStatus(StepStatus.CANCELLED);
        o.setRequestJson(objectMapper.writeValueAsString(fullRequest(false, false)));
        o.setCreatedAt(Instant.now().minusSeconds(60));
        o.setUpdatedAt(Instant.now().minusSeconds(60));
        return o;
    }
}