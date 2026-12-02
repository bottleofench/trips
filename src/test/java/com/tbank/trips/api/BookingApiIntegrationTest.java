package com.tbank.trips.api;

import com.tbank.trips.domain.booking.ChangeStatus;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.domain.booking.StepStatus;
import com.tbank.trips.domain.booking.TripStatus;
import com.tbank.trips.domain.booking.TripType;
import com.tbank.trips.dto.booking.CreateTrip;
import com.tbank.trips.dto.booking.Extras;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.dto.booking.HotelSelection;
import com.tbank.trips.dto.booking.TripSnapshot;
import com.tbank.trips.dto.booking.TripSnapshot.BookedFlight;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.provider.kafka.ProviderWorker;
import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestContextManager;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import static com.tbank.trips.api.BookingApiClient.CATALOG;
import static com.tbank.trips.api.BookingApiClient.IDEMPOTENCY_KEY;
import static com.tbank.trips.api.BookingApiClient.SIMULATION;
import static com.tbank.trips.api.BookingApiClient.TRIPS;
import static com.tbank.trips.api.BookingApiClient.newKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:booking-api-tests;DB_CLOSE_DELAY=-1",
        "saga.step-timeout=4s",
        "saga.compensation-retry-after=700ms",
        "saga.max-compensation-attempts=3",
        "saga.scan-ms=100",
        "saga.outbox-poll-ms=50"
})
@ActiveProfiles("embedded")
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers",
        topics = {Topics.FLIGHT, Topics.HOTEL, Topics.INSURANCE, Topics.TRANSFER, Topics.REPLIES, Topics.DLT})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Execution(ExecutionMode.SAME_THREAD)
class BookingApiIntegrationTest {

    private static final String ORIGIN = "OMS";
    private static final String DESTINATION = "MOW";
    private static final int GUESTS = 2;

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private ProviderWorker worker;
    @Autowired private MockFlightProvider flightProvider;
    @Autowired private MockHotelProvider hotelProvider;
    @Autowired private MockInsuranceProvider insuranceProvider;
    @Autowired private MockTransferProvider transferProvider;

    private BookingApiClient api;
    private LocalDate departure;
    private LocalDate returnDate;
    private FlightOffer outbound;
    private FlightOffer inbound;
    private FlightOffer alternativeReturn;
    private HotelOffer hotel;
    private HotelOffer alternativeHotel;
    private Extras extras;

    @BeforeAll
    void prepareCatalog() throws Exception {
        api = new BookingApiClient(MockMvcBuilders.webAppContextSetup(context).build(), json);
        await("Kafka listeners to be ready").atMost(Duration.ofSeconds(30)).untilAsserted(
                () -> api.expect(get("/internal/ready"), OK));

        departure = LocalDate.now().plusDays(14);
        returnDate = departure.plusDays(4);
        outbound = api.flights(ORIGIN, DESTINATION, departure, GUESTS).getFirst();
        List<FlightOffer> returnFlights = api.flights(DESTINATION, ORIGIN, returnDate, GUESTS);
        inbound = returnFlights.getFirst();
        alternativeReturn = returnFlights.get(1);
        List<HotelOffer> hotels = api.hotels(DESTINATION, departure, returnDate, GUESTS);
        hotel = hotels.getFirst();
        alternativeHotel = hotels.get(1);
        extras = api.extras();
    }

    @AfterAll
    void closeSharedTestContext() {
        // Close the context once, after all nested scenarios and before JVM shutdown.
        new TestContextManager(BookingApiIntegrationTest.class).getTestContext()
                .markApplicationContextDirty(HierarchyMode.CURRENT_LEVEL);
    }

    @BeforeEach
    void resetFailureSimulators() {
        worker.reset();
        flightProvider.reset();
        hotelProvider.reset();
        insuranceProvider.reset();
        transferProvider.reset();
    }

    @Nested
    class CatalogAndSwagger {

        @Test
        void returnsOffersAndPricesForTheRequestedDatesAndRoute() {
            assertThat(outbound.origin()).isEqualTo(ORIGIN);
            assertThat(outbound.destination()).isEqualTo(DESTINATION);
            assertThat(outbound.date()).isEqualTo(departure);
            assertThat(outbound.price()).isPositive();
            assertThat(inbound.id()).isNotEqualTo(alternativeReturn.id());
            assertThat(hotel.destination()).isEqualTo(DESTINATION);
            assertThat(hotel.price()).isPositive();
            assertThat(hotel.id()).isNotEqualTo(alternativeHotel.id());
            assertThat(extras.currency()).isEqualTo("RUB");
            assertThat(extras.insurance()).isPositive();
            assertThat(extras.transfer()).isPositive();
        }

        @Test
        void rejectsTheSameDepartureAndArrivalCityAndAnEmptyHotelStay() throws Exception {
            api.expect(get(CATALOG + "/flights").param("origin", ORIGIN).param("destination", ORIGIN)
                    .param("date", departure.toString()), BAD_REQUEST);
            api.expect(get(CATALOG + "/hotels").param("destination", DESTINATION)
                    .param("checkInDate", departure.toString()).param("checkOutDate", departure.toString()),
                    BAD_REQUEST);
        }

        @Test
        void publishesTheBookingCatalogAndSimulationOperationsInOpenApi() throws Exception {
            JsonNode openApi = api.openApi();
            JsonNode paths = openApi.path("paths");
            for (String endpoint : List.of("flights", "hotels", "extras")) {
                assertOperation(paths, CATALOG + "/" + endpoint, "get", "Catalog", "200");
            }
            assertOperation(paths, TRIPS, "post", "Trips", "202");
            assertOperation(paths, TRIPS + "/{id}", "get", "Trips", "200");
            assertOperation(paths, TRIPS + "/by-key/{key}", "get", "Trips", "200");
            assertOperation(paths, TRIPS + "/{id}/flights/{direction}", "put", "Trips", "202");
            assertOperation(paths, TRIPS + "/{id}/hotel", "put", "Trips", "202");
            assertOperation(paths, TRIPS + "/{id}/cancel", "post", "Trips", "202");
            for (String endpoint : List.of("flight", "hotel", "insurance", "transfer", "{step}/hang", "{step}/cancel")) {
                assertOperation(paths, SIMULATION + "/" + endpoint, "post", "Simulation", "200");
            }
            assertOperation(paths, SIMULATION + "/{step}", "delete", "Simulation", "200");
            assertOperation(paths, SIMULATION + "/{step}", "get", "Simulation", "200");

            JsonNode schemas = openApi.path("components").path("schemas");
            assertThat(textValues(schemas.path("CreateTrip").path("required")))
                    .containsExactlyInAnyOrder("tripType", "origin", "destination", "departureDate", "guests",
                            "outboundFlightId");
            assertThat(textValues(schemas.path("FlightChoice").path("required"))).containsExactly("flightId");
            assertThat(textValues(schemas.path("HotelSelection").path("required")))
                    .containsExactlyInAnyOrder("hotelId", "checkInDate", "checkOutDate");
            JsonNode hotelChoice = schemas.path("HotelChoice");
            assertThat(textValues(hotelChoice.path("required"))).containsExactly("hotelId");
            assertThat(textValues(hotelChoice.path("properties").path("hotelId").path("type")))
                    .containsExactlyInAnyOrder("string", "null");
        }
    }

    @Nested
    class Creation {

        @Test
        void confirmsAOneWayFlightAndSkipsUnselectedServices() throws Exception {
            TripSnapshot trip = api.createConfirmed(oneWay());

            assertThat(trip.tripType()).isEqualTo(TripType.ONE_WAY);
            assertThat(trip.flights()).hasSize(1);
            assertConfirmedFlight(trip, Direction.OUTBOUND, outbound);
            assertThat(trip.hotel()).isNull();
            assertThat(trip.insurance().status()).isEqualTo(StepStatus.NOT_REQUESTED);
            assertThat(trip.transfer().status()).isEqualTo(StepStatus.NOT_REQUESTED);
            assertThat(trip.totalPrice()).isEqualTo(outbound.price());
        }

        @Test
        void confirmsBothFlightDirectionsTheHotelAndExtrasAtCatalogPrices() throws Exception {
            TripSnapshot trip = api.createConfirmed(withStay(TripType.ROUND_TRIP));

            assertThat(trip.flights()).hasSize(2);
            assertConfirmedFlight(trip, Direction.OUTBOUND, outbound);
            assertConfirmedFlight(trip, Direction.RETURN, inbound);
            assertThat(flight(trip, Direction.RETURN).bookingId())
                    .isNotEqualTo(flight(trip, Direction.OUTBOUND).bookingId());
            assertThat(trip.hotel().id()).isEqualTo(hotel.id());
            assertThat(trip.hotel().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(trip.hotel().bookingId()).isNotBlank();
            assertThat(trip.insurance().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(trip.transfer().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(trip.totalPrice()).isEqualTo(outbound.price() + inbound.price() + hotel.price()
                    + extras.insurance() + extras.transfer());
            assertThat(trip.currency()).isEqualTo(extras.currency());
        }

        @Test
        void concurrentRequestsWithTheSameKeyReturnTheSameBooking() throws Exception {
            String key = newKey();
            CreateTrip request = oneWay();
            CountDownLatch start = new CountDownLatch(1);
            Callable<TripSnapshot> submit = () -> {
                start.await();
                return api.create(request, key);
            };
            String id;
            try (var executor = Executors.newFixedThreadPool(2)) {
                var first = executor.submit(submit);
                var second = executor.submit(submit);
                start.countDown();
                id = first.get(10, TimeUnit.SECONDS).id();
                assertThat(second.get(10, TimeUnit.SECONDS).id()).isEqualTo(id);
            }

            TripSnapshot confirmed = api.awaitStatus(id, TripStatus.COMPLETED);
            assertThat(api.getByKey(key)).isEqualTo(confirmed);
            assertThat(api.create(request, key)).isEqualTo(confirmed);
            api.expect(api.createRequest(withStay(TripType.ONE_WAY)).header(IDEMPOTENCY_KEY, key), CONFLICT);
        }

        @Test
        void rejectsMissingIdempotencyKeyAndAnOfferFromADifferentRoute() throws Exception {
            api.expect(api.createRequest(oneWay()), BAD_REQUEST);
            CreateTrip invalid = new CreateTrip(TripType.ONE_WAY, ORIGIN, DESTINATION, departure, null, GUESTS,
                    inbound.id(), null, null, false, false);
            api.expect(api.createRequest(invalid).header(IDEMPOTENCY_KEY, newKey()), BAD_REQUEST);
        }

        @Test
        void returnsNotFoundForAnUnknownOrderIdOrCreationKey() throws Exception {
            api.expect(get(TRIPS + "/{id}", newKey()), NOT_FOUND);
            api.expect(get(TRIPS + "/by-key/{key}", newKey()), NOT_FOUND);
        }
    }

    @Nested
    class ProviderFailures {

        @Test
        void rejectsNonPositiveSimulationCounts() throws Exception {
            for (String endpoint : List.of("flight", "hotel", "insurance", "transfer", "hotel/hang", "hotel/cancel")) {
                api.expect(post(SIMULATION + "/" + endpoint).param("count", "0"), BAD_REQUEST);
            }
        }

        @Test
        void canArmTwoFlightAndTwoHotelRejectionsBeforeTheSameBooking() throws Exception {
            api.expect(post(SIMULATION + "/flight").param("direction", "RETURN").param("count", "2"), OK);
            api.simulateFailure("hotel");
            api.simulateFailure("hotel");
            TripSnapshot started = api.create(withStay(TripType.ROUND_TRIP));
            TripSnapshot failedFlight = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(failedFlight.waitingDirection()).isEqualTo(Direction.RETURN);
            assertConfirmedFlight(failedFlight, Direction.OUTBOUND, outbound);

            api.chooseFlight(started.id(), Direction.RETURN, alternativeReturn.id());
            TripSnapshot nextFlight = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(nextFlight.waitingDirection()).isEqualTo(Direction.RETURN);
            assertThat(flight(nextFlight, Direction.RETURN).id()).isEqualTo(alternativeReturn.id());
            api.chooseFlight(started.id(), Direction.RETURN, inbound.id());

            TripSnapshot failedHotel = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_HOTEL);
            assertThat(failedHotel.hotel().status()).isEqualTo(StepStatus.FAILED);
            api.chooseHotel(started.id(), alternativeHotel.id(), newKey());
            TripSnapshot nextHotel = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_HOTEL);
            assertThat(nextHotel.hotel().id()).isEqualTo(alternativeHotel.id());
            api.chooseHotel(started.id(), alternativeHotel.id(), newKey());

            TripSnapshot finished = api.awaitStatus(started.id(), TripStatus.COMPLETED);
            assertThat(finished.hotel().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(flight(finished, Direction.OUTBOUND)).isEqualTo(flight(failedFlight, Direction.OUTBOUND));
        }

        @Test
        void canReplaceTheReturnFirstWhenBothFlightsFail() throws Exception {
            List<FlightOffer> sameDayReturns = api.flights(DESTINATION, ORIGIN, departure, GUESTS);
            FlightOffer originalReturn = sameDayReturns.get(1);
            FlightOffer replacementReturn = sameDayReturns.get(2);
            api.expect(post(SIMULATION + "/flight").param("count", "2"), OK);
            TripSnapshot started = api.create(new CreateTrip(TripType.ROUND_TRIP, ORIGIN, DESTINATION,
                    departure, departure, GUESTS, outbound.id(), originalReturn.id(), null, false, false));
            TripSnapshot waiting = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(flight(waiting, Direction.OUTBOUND).status()).isEqualTo(StepStatus.FAILED);
            assertThat(flight(waiting, Direction.RETURN).status()).isEqualTo(StepStatus.FAILED);

            api.expect(api.chooseFlightRequest(started.id(), Direction.RETURN, sameDayReturns.getFirst().id()),
                    BAD_REQUEST);
            api.chooseFlight(started.id(), Direction.RETURN, replacementReturn.id());

            TripSnapshot remaining = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(flight(remaining, Direction.OUTBOUND).status()).isEqualTo(StepStatus.FAILED);
            assertConfirmedFlight(remaining, Direction.RETURN, replacementReturn);
            api.chooseFlight(started.id(), Direction.OUTBOUND, outbound.id());

            TripSnapshot confirmed = api.awaitStatus(started.id(), TripStatus.COMPLETED);
            assertConfirmedFlight(confirmed, Direction.OUTBOUND, outbound);
            assertThat(flight(confirmed, Direction.RETURN)).isEqualTo(flight(remaining, Direction.RETURN));
        }

        @Test
        void replacesAFailedReturnWithoutRebookingTheOutbound() throws Exception {
            api.simulateFlightFailure(Direction.RETURN);
            TripSnapshot created = api.create(request(TripType.ROUND_TRIP, null, false, false));
            TripSnapshot waiting = api.awaitStatus(created.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(waiting.waitingDirection()).isEqualTo(Direction.RETURN);
            assertThat(flight(waiting, Direction.RETURN).status()).isEqualTo(StepStatus.FAILED);
            assertConfirmedFlight(waiting, Direction.OUTBOUND, outbound);
            api.expect(api.chooseFlightRequest(created.id(), Direction.OUTBOUND, outbound.id()), CONFLICT);

            api.chooseFlight(created.id(), Direction.RETURN, alternativeReturn.id());

            TripSnapshot confirmed = api.awaitStatus(created.id(), TripStatus.COMPLETED);
            assertConfirmedFlight(confirmed, Direction.RETURN, alternativeReturn);
            assertThat(flight(confirmed, Direction.OUTBOUND)).isEqualTo(flight(waiting, Direction.OUTBOUND));
            assertThat(confirmed.waitingDirection()).isNull();
        }

        @Test
        void replacesARejectedHotelDuringInitialBooking() throws Exception {
            api.simulateFailure("hotel");
            TripSnapshot created = api.create(withStay(TripType.ONE_WAY));
            TripSnapshot waiting = api.awaitStatus(created.id(), TripStatus.WAITING_FOR_HOTEL);
            assertThat(waiting.failureReason()).contains("Hotel provider unavailable");
            assertThat(waiting.hotel().status()).isEqualTo(StepStatus.FAILED);
            assertConfirmedFlight(waiting, Direction.OUTBOUND, outbound);

            api.chooseHotel(created.id(), alternativeHotel.id(), newKey());

            TripSnapshot confirmed = api.awaitStatus(created.id(), TripStatus.COMPLETED);
            assertThat(confirmed.hotel().id()).isEqualTo(alternativeHotel.id());
            assertThat(confirmed.hotel().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(confirmed.transfer().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(flight(confirmed, Direction.OUTBOUND)).isEqualTo(flight(waiting, Direction.OUTBOUND));
        }

        @Test
        void declinesAnUnavailableHotelAndItsTransferUsingAnExplicitNull() throws Exception {
            api.simulateFailure("hotel");
            TripSnapshot created = api.create(withStay(TripType.ONE_WAY));
            TripSnapshot waiting = api.awaitStatus(created.id(), TripStatus.WAITING_FOR_HOTEL);
            api.expect(put(TRIPS + "/{id}/hotel", created.id()).header(IDEMPOTENCY_KEY, newKey())
                    .contentType(MediaType.APPLICATION_JSON).content("{}"), BAD_REQUEST);

            api.chooseHotel(created.id(), null, newKey());

            TripSnapshot confirmed = api.awaitStatus(created.id(), TripStatus.COMPLETED);
            assertThat(confirmed.hotel()).isNull();
            assertThat(confirmed.transfer().status()).isEqualTo(StepStatus.NOT_REQUESTED);
            assertThat(confirmed.insurance().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(flight(confirmed, Direction.OUTBOUND)).isEqualTo(flight(waiting, Direction.OUTBOUND));
            assertThat(confirmed.totalPrice()).isEqualTo(outbound.price() + extras.insurance());
        }

        @Test
        void hangsOnlyTheSelectedFlightDirection() throws Exception {
            api.expect(post(SIMULATION + "/hotel/hang").param("direction", "RETURN"), BAD_REQUEST);
            api.expect(post(SIMULATION + "/flight/hang").param("direction", "RETURN"), OK);
            TripSnapshot started = api.create(request(TripType.ROUND_TRIP, null, false, false));

            TripSnapshot waiting = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(waiting.waitingDirection()).isEqualTo(Direction.RETURN);
            assertThat(waiting.failureReason()).contains("provider timed out");
            assertConfirmedFlight(waiting, Direction.OUTBOUND, outbound);
        }

        @Test
        void clearsAllPendingFailuresForOneDirection() throws Exception {
            var outboundSimulation = get(SIMULATION + "/flight").param("direction", "OUTBOUND");
            var returnSimulation = get(SIMULATION + "/flight").param("direction", "RETURN");
            assertThat(json.readTree(api.expect(returnSimulation, OK).getResponse().getContentAsByteArray())
                    .path("active").asBoolean()).isFalse();
            api.simulateFlightFailure(Direction.OUTBOUND);
            api.simulateFlightFailure(Direction.RETURN);
            api.expect(post(SIMULATION + "/flight/hang").param("direction", "RETURN"), OK);
            api.expect(post(SIMULATION + "/flight/cancel").param("direction", "RETURN").param("count", "3"), OK);
            api.expect(delete(SIMULATION + "/hotel").param("direction", "RETURN"), BAD_REQUEST);
            assertThat(json.readTree(api.expect(returnSimulation, OK).getResponse().getContentAsByteArray())
                    .path("active").asBoolean()).isTrue();

            var clearReturn = delete(SIMULATION + "/flight").param("direction", "RETURN");
            api.expect(clearReturn, OK);
            api.expect(clearReturn, OK);
            assertThat(json.readTree(api.expect(returnSimulation, OK).getResponse().getContentAsByteArray())
                    .path("active").asBoolean()).isFalse();
            assertThat(json.readTree(api.expect(outboundSimulation, OK).getResponse().getContentAsByteArray())
                    .path("active").asBoolean()).isTrue();

            TripSnapshot started = api.create(request(TripType.ROUND_TRIP, null, false, false));
            TripSnapshot waiting = api.awaitStatus(started.id(), TripStatus.WAITING_FOR_FLIGHT);
            assertThat(waiting.waitingDirection()).isEqualTo(Direction.OUTBOUND);
            assertConfirmedFlight(waiting, Direction.RETURN, inbound);
            assertThat(json.readTree(api.expect(outboundSimulation, OK).getResponse().getContentAsByteArray())
                    .path("active").asBoolean()).isFalse();
            api.chooseFlight(started.id(), Direction.OUTBOUND, outbound.id());
            api.awaitStatus(started.id(), TripStatus.COMPLETED);

            api.cancel(started.id(), newKey());
            api.awaitStatus(started.id(), TripStatus.CANCELLED);
        }

        @Test
        void failsCancellationOnlyForTheSelectedFlightDirection() throws Exception {
            TripSnapshot booked = api.createConfirmed(request(TripType.ROUND_TRIP, null, false, false));
            api.expect(post(SIMULATION + "/flight/cancel").param("direction", "OUTBOUND").param("count", "3"), OK);

            api.cancel(booked.id(), newKey());

            TripSnapshot failed = api.awaitStatus(booked.id(), TripStatus.COMPENSATION_FAILED);
            assertThat(flight(failed, Direction.RETURN).status()).isEqualTo(StepStatus.CANCELLED);
            assertConfirmedFlight(failed, Direction.OUTBOUND, outbound);
        }

        @Test
        void timesOutTheHotelAndAllowsTheCustomerToCancelTheWaitingOrder() throws Exception {
            api.simulateTimeout("hotel");
            TripSnapshot created = api.create(withStay(TripType.ONE_WAY));
            TripSnapshot waiting = api.awaitStatus(created.id(), TripStatus.WAITING_FOR_HOTEL);
            assertThat(waiting.failureReason()).contains("HOTEL provider timed out");
            assertThat(waiting.hotel().status()).isEqualTo(StepStatus.FAILED);
            assertConfirmedFlight(waiting, Direction.OUTBOUND, outbound);

            api.cancel(created.id(), newKey());

            TripSnapshot cancelled = api.awaitStatus(created.id(), TripStatus.CANCELLED);
            assertThat(flight(cancelled, Direction.OUTBOUND).status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(cancelled.totalPrice()).isZero();
        }

        @Test
        void compensatesTheFlightAndHotelWhenInsuranceFails() throws Exception {
            api.simulateFailure("insurance");
            TripSnapshot created = api.create(withStay(TripType.ONE_WAY));
            TripSnapshot failed = api.awaitStatus(created.id(), TripStatus.FAILED);

            assertThat(failed.failureReason()).contains("Insurance provider unavailable");
            assertThat(flight(failed, Direction.OUTBOUND).status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(failed.hotel().status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(failed.insurance().status()).isEqualTo(StepStatus.FAILED);
            assertThat(failed.transfer().status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(failed.totalPrice()).isZero();
        }

        @Test
        void keepsTheHotelAndFlightConfirmedWhenTheInitialTransferFails() throws Exception {
            api.simulateFailure("transfer");
            TripSnapshot confirmed = api.createConfirmed(withStay(TripType.ONE_WAY));

            assertConfirmedFlight(confirmed, Direction.OUTBOUND, outbound);
            assertThat(confirmed.hotel().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(confirmed.transfer().status()).isEqualTo(StepStatus.FAILED);
            assertThat(confirmed.failureReason()).contains("Transfer provider unavailable");
            assertThat(confirmed.totalPrice()).isEqualTo(outbound.price() + hotel.price() + extras.insurance());
        }
    }

    @Nested
    class HotelChanges {

        @Test
        void replacesAConfirmedHotelAndTransferAndReusesTheChangeOperationOnRetry() throws Exception {
            TripSnapshot original = api.createConfirmed(withStay(TripType.ONE_WAY));
            String key = newKey();
            TripSnapshot accepted = api.chooseHotel(original.id(), alternativeHotel.id(), key);

            assertThat(accepted.operationId()).isNotBlank();
            assertThat(accepted.hotelChange().status()).isEqualTo(ChangeStatus.IN_PROGRESS);
            assertThat(accepted.hotel()).isEqualTo(original.hotel());
            TripSnapshot changed = api.awaitHotelChange(original.id(), accepted.operationId(), ChangeStatus.SUCCEEDED);
            assertThat(changed.status()).isEqualTo(TripStatus.COMPLETED);
            assertThat(changed.hotel().id()).isEqualTo(alternativeHotel.id());
            assertThat(changed.hotel().bookingId()).isNotEqualTo(original.hotel().bookingId());
            assertThat(changed.transfer().status()).isEqualTo(StepStatus.SUCCESS);
            assertThat(changed.transfer().bookingId()).isNotEqualTo(original.transfer().bookingId());
            assertThat(changed.flights()).isEqualTo(original.flights());
            assertThat(changed.insurance()).isEqualTo(original.insurance());

            TripSnapshot replayed = api.chooseHotel(original.id(), alternativeHotel.id(), key);
            assertThat(replayed.operationId()).isEqualTo(accepted.operationId());
            assertThat(replayed.hotel()).isEqualTo(changed.hotel());
            assertThat(replayed.transfer()).isEqualTo(changed.transfer());
        }

        @Test
        void keepsTheOriginalHotelAndTransferWhenTheReplacementTransferFails() throws Exception {
            TripSnapshot original = api.createConfirmed(withStay(TripType.ONE_WAY));
            api.simulateFailure("transfer");
            TripSnapshot accepted = api.chooseHotel(original.id(), alternativeHotel.id(), newKey());

            TripSnapshot restored = api.awaitHotelChange(original.id(), accepted.operationId(), ChangeStatus.FAILED);
            assertThat(restored.status()).isEqualTo(TripStatus.COMPLETED);
            assertThat(restored.hotelChange().failureReason()).contains("Transfer provider unavailable");
            assertThat(restored.hotel()).isEqualTo(original.hotel());
            assertThat(restored.transfer()).isEqualTo(original.transfer());
            assertThat(restored.totalPrice()).isEqualTo(original.totalPrice());
        }
    }

    @Nested
    class Cancellation {

        @Test
        void cancelsAllConfirmedServicesAndReplaysTheSameCancellation() throws Exception {
            TripSnapshot confirmed = api.createConfirmed(withStay(TripType.ROUND_TRIP));
            String key = newKey();
            api.cancel(confirmed.id(), key);
            TripSnapshot cancelled = api.awaitStatus(confirmed.id(), TripStatus.CANCELLED);

            assertThat(cancelled.flights()).allSatisfy(flight ->
                    assertThat(flight.status()).isEqualTo(StepStatus.CANCELLED));
            assertThat(cancelled.hotel().status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(cancelled.insurance().status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(cancelled.transfer().status()).isEqualTo(StepStatus.CANCELLED);
            assertThat(cancelled.totalPrice()).isZero();
            assertThat(api.cancel(confirmed.id(), key)).isEqualTo(cancelled);
        }

        @Test
        void retriesTemporaryCancellationFailures() throws Exception {
            TripSnapshot confirmed = api.createConfirmed(oneWay());
            api.simulateCancellationFailures("flight", 2);
            assertThat(api.cancel(confirmed.id(), newKey()).status()).isEqualTo(TripStatus.COMPENSATING);

            TripSnapshot cancelled = api.awaitStatus(confirmed.id(), TripStatus.CANCELLED);
            assertThat(flight(cancelled, Direction.OUTBOUND).status()).isEqualTo(StepStatus.CANCELLED);
        }

        @Test
        void reportsManualReviewWhenCancellationRetriesAreExhausted() throws Exception {
            TripSnapshot confirmed = api.createConfirmed(oneWay());
            api.simulateCancellationFailures("flight", 10);
            api.cancel(confirmed.id(), newKey());

            TripSnapshot review = api.awaitStatus(confirmed.id(), TripStatus.COMPENSATION_FAILED);
            assertThat(review.failureReason()).contains("FLIGHT cancellation requires manual review after 3 attempts");
            assertThat(review.flights()).isEqualTo(confirmed.flights());
        }
    }

    private CreateTrip oneWay() {
        return request(TripType.ONE_WAY, null, false, false);
    }

    private CreateTrip withStay(TripType type) {
        return request(type, new HotelSelection(hotel.id(), departure, returnDate), true, true);
    }

    private CreateTrip request(TripType type, HotelSelection stay, boolean insurance, boolean transfer) {
        boolean roundTrip = type == TripType.ROUND_TRIP;
        return new CreateTrip(type, ORIGIN, DESTINATION, departure, roundTrip ? returnDate : null, GUESTS,
                outbound.id(), roundTrip ? inbound.id() : null, stay, insurance, transfer);
    }

    private static BookedFlight flight(TripSnapshot trip, Direction direction) {
        return trip.flights().stream().filter(flight -> flight.direction() == direction)
                .findFirst().orElseThrow(() -> new AssertionError("Missing " + direction + " flight in " + trip.id()));
    }

    private static void assertConfirmedFlight(TripSnapshot trip, Direction direction, FlightOffer offer) {
        BookedFlight flight = flight(trip, direction);
        assertThat(flight.id()).isEqualTo(offer.id());
        assertThat(flight.status()).isEqualTo(StepStatus.SUCCESS);
        assertThat(flight.bookingId()).isNotBlank();
    }

    private static List<String> textValues(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).map(JsonNode::asString).toList();
    }

    private static void assertOperation(JsonNode paths, String path, String method, String tag, String response) {
        JsonNode operation = paths.path(path).path(method);
        assertThat(operation.isObject()).as(method + " " + path).isTrue();
        assertThat(operation.path("tags").get(0).asString()).isEqualTo(tag);
        assertThat(operation.path("responses").has(response)).isTrue();
        if (tag.equals("Trips") && !method.equals("get")) {
            assertThat(StreamSupport.stream(operation.path("parameters").spliterator(), false))
                    .anySatisfy(parameter -> {
                        assertThat(parameter.path("in").asString()).isEqualTo("header");
                        assertThat(parameter.path("name").asString()).isEqualTo(IDEMPOTENCY_KEY);
                        assertThat(parameter.path("required").asBoolean()).isTrue();
                        JsonNode schema = parameter.path("schema");
                        assertThat(schema.path("minLength").asInt()).isEqualTo(1);
                        assertThat(schema.path("maxLength").asInt()).isEqualTo(200);
                    });
        }
    }
}
