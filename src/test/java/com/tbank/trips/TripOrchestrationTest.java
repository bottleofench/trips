package com.tbank.trips;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import com.tbank.trips.repository.TripOrderRepository;
import com.tbank.trips.service.TripService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class TripOrchestrationTest {

    @Autowired TripService tripService;
    @Autowired TripOrderRepository repo;
    @Autowired
    ObjectMapper objectMapper;

    @Autowired MockFlightProvider    flight;
    @Autowired MockHotelProvider     hotel;
    @Autowired MockInsuranceProvider insurance;
    @Autowired MockTransferProvider  transfer;

    @BeforeEach
    void reset() {
        repo.deleteAll();
        flight.reset();
        hotel.reset();
        insurance.reset();
        transfer.reset();
    }

    private CreateTripRequest fullRequest(boolean withIns, boolean withTr) {
        return new CreateTripRequest(
                "MOW", "LED",
                LocalDate.now().plusDays(7),
                LocalDate.now().plusDays(10),
                2, withIns, withTr);
    }

    @Test
    void happyPath_completesAllSteps() {
        TripOrder order = tripService.createTrip(fullRequest(true, true), "k-happy");

        assertThat(order.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getFlightBookingId()).isNotNull();
        assertThat(order.getHotelBookingId()).isNotNull();
    }

    @Test
    void optionalSteps_areSkippedWhenNotRequested() {
        TripOrder order = tripService.createTrip(fullRequest(false, false), "k-opt");

        assertThat(order.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.CANCELLED);
    }

    @Test
    void flightFailure_noCompensationNeeded() {
        flight.failNext();

        TripOrder order = tripService.createTrip(fullRequest(true, true), "k-flight-fail");

        assertThat(order.getStatus()).isEqualTo(TripStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getHotelBookingId()).isNull();
    }

    @Test
    void hotelFailure_bothAttemptsFail_flightIsCompensated() {
        hotel.failNext();
        hotel.failNext(); // замена тоже падает

        TripOrder order = tripService.createTrip(fullRequest(true, true), "k-hotel-fail");

        assertThat(order.getStatus()).isEqualTo(TripStatus.FAILED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelBookingId()).isNull();
    }

    @Test
    void hotelFailure_replacementSucceeds_orderCompletes() {
        hotel.failNext(); // только первая попытка падает, вторая — успех

        TripOrder order = tripService.createTrip(fullRequest(false, false), "k-hotel-replace");

        assertThat(order.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.SUCCESS);
        assertThat(order.getHotelBookingId()).isNotNull();
    }

    @Test
    void insuranceFailure_compensatesFlightAndHotel() {
        insurance.failNext();

        TripOrder order = tripService.createTrip(fullRequest(true, true), "k-ins-fail");

        assertThat(order.getStatus()).isEqualTo(TripStatus.FAILED);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.PENDING);
    }

    @Test
    void transferFailure_compensatesEverything() {
        transfer.failNext();

        TripOrder order = tripService.createTrip(fullRequest(true, true), "k-tr-fail");

        assertThat(order.getStatus()).isEqualTo(TripStatus.FAILED);
        assertThat(order.getTransferStatus()).isEqualTo(StepStatus.FAILED);
        assertThat(order.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getHotelStatus()).isEqualTo(StepStatus.CANCELLED);
        assertThat(order.getInsuranceStatus()).isEqualTo(StepStatus.CANCELLED);
    }

    @Test
    void idempotencyKey_returnsSameOrder() {
        CreateTripRequest req = fullRequest(false, false);
        TripOrder first  = tripService.createTrip(req, "k-idem");
        TripOrder second = tripService.createTrip(req, "k-idem");

        assertThat(first.getId()).isEqualTo(second.getId());
        assertThat(repo.count()).isEqualTo(1);
    }

    @Test
    void recovery_resumesInProgressOrder() throws Exception {
        CreateTripRequest req = fullRequest(false, false);

        TripOrder stuck = new TripOrder();
        stuck.setId(UUID.randomUUID().toString());
        stuck.setIdempotencyKey("k-recovery");
        stuck.setStatus(TripStatus.IN_PROGRESS);
        stuck.setFlightStatus(StepStatus.PENDING);
        stuck.setHotelStatus(StepStatus.PENDING);
        stuck.setInsuranceStatus(StepStatus.CANCELLED);
        stuck.setTransferStatus(StepStatus.CANCELLED);
        stuck.setRequestJson(objectMapper.writeValueAsString(req));
        stuck.setCreatedAt(Instant.now());
        stuck.setUpdatedAt(Instant.now());
        repo.save(stuck);

        tripService.recoverOnStartup();

        TripOrder recovered = repo.findById(stuck.getId()).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(TripStatus.COMPLETED);
        assertThat(recovered.getFlightBookingId()).isNotNull();
        assertThat(recovered.getHotelBookingId()).isNotNull();
    }

    @Test
    void recovery_completesCompensation() throws Exception {
        CreateTripRequest req = fullRequest(false, false);

        // Имитируем «зависшую» компенсацию: полёт был забронирован и не отменён
        TripOrder stuck = new TripOrder();
        stuck.setId(UUID.randomUUID().toString());
        stuck.setIdempotencyKey("k-comp");
        stuck.setStatus(TripStatus.COMPENSATING);
        stuck.setFlightStatus(StepStatus.SUCCESS);
        stuck.setFlightBookingId("FL-stuck");
        stuck.setHotelStatus(StepStatus.FAILED);
        stuck.setInsuranceStatus(StepStatus.CANCELLED);
        stuck.setTransferStatus(StepStatus.CANCELLED);
        stuck.setRequestJson(objectMapper.writeValueAsString(req));
        stuck.setCreatedAt(Instant.now());
        stuck.setUpdatedAt(Instant.now());
        repo.save(stuck);

        tripService.recoverOnStartup();

        TripOrder recovered = repo.findById(stuck.getId()).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(TripStatus.FAILED);
        assertThat(recovered.getFlightStatus()).isEqualTo(StepStatus.CANCELLED);
    }
}