package com.tbank.trips.api;

import com.tbank.trips.domain.booking.ChangeStatus;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.domain.booking.TripStatus;
import com.tbank.trips.dto.booking.CreateTrip;
import com.tbank.trips.dto.booking.Extras;
import com.tbank.trips.dto.booking.FlightChoice;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelChoice;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.dto.booking.TripSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import static org.awaitility.Awaitility.await;
import static org.springframework.http.HttpStatus.ACCEPTED;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

final class BookingApiClient {

    static final String TRIPS = "/api/v2/trips";
    static final String CATALOG = "/api/v2/catalog";
    static final String SIMULATION = "/api/admin/simulate-fail";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final MockMvc mvc;
    private final ObjectMapper json;

    BookingApiClient(MockMvc mvc, ObjectMapper json) {
        this.mvc = mvc;
        this.json = json;
    }

    MvcResult expect(MockHttpServletRequestBuilder request, HttpStatus expected) throws Exception {
        return mvc.perform(request).andExpect(status().is(expected.value())).andReturn();
    }

    List<FlightOffer> flights(String origin, String destination, LocalDate date, int guests) throws Exception {
        return List.of(read(get(CATALOG + "/flights")
                .param("origin", origin)
                .param("destination", destination)
                .param("date", date.toString())
                .param("guests", String.valueOf(guests)), OK, FlightOffer[].class));
    }

    List<HotelOffer> hotels(String destination, LocalDate checkIn, LocalDate checkOut, int guests) throws Exception {
        return List.of(read(get(CATALOG + "/hotels")
                .param("destination", destination)
                .param("checkInDate", checkIn.toString())
                .param("checkOutDate", checkOut.toString())
                .param("guests", String.valueOf(guests)), OK, HotelOffer[].class));
    }

    Extras extras() throws Exception {
        return read(get(CATALOG + "/extras"), OK, Extras.class);
    }

    TripSnapshot create(CreateTrip request) throws Exception {
        return create(request, newKey());
    }

    TripSnapshot create(CreateTrip request, String key) throws Exception {
        return read(createRequest(request).header(IDEMPOTENCY_KEY, key), ACCEPTED, TripSnapshot.class);
    }

    MockHttpServletRequestBuilder createRequest(CreateTrip request) {
        return withJson(post(TRIPS), request);
    }

    TripSnapshot getById(String id) throws Exception {
        return read(get(TRIPS + "/{id}", id), OK, TripSnapshot.class);
    }

    TripSnapshot getByKey(String key) throws Exception {
        return read(get(TRIPS + "/by-key/{key}", key), OK, TripSnapshot.class);
    }

    TripSnapshot chooseFlight(String id, Direction direction, String flightId) throws Exception {
        return read(chooseFlightRequest(id, direction, flightId), ACCEPTED, TripSnapshot.class);
    }

    MockHttpServletRequestBuilder chooseFlightRequest(String id, Direction direction, String flightId) {
        return withJson(put(TRIPS + "/{id}/flights/{direction}", id, direction)
                .header(IDEMPOTENCY_KEY, newKey()), new FlightChoice(flightId));
    }

    TripSnapshot chooseHotel(String id, String hotelId, String key) throws Exception {
        return read(withJson(put(TRIPS + "/{id}/hotel", id).header(IDEMPOTENCY_KEY, key),
                new HotelChoice(hotelId)), ACCEPTED, TripSnapshot.class);
    }

    TripSnapshot cancel(String id, String key) throws Exception {
        return read(post(TRIPS + "/{id}/cancel", id).header(IDEMPOTENCY_KEY, key), ACCEPTED, TripSnapshot.class);
    }

    TripSnapshot createConfirmed(CreateTrip request) throws Exception {
        return awaitStatus(create(request).id(), TripStatus.COMPLETED);
    }

    TripSnapshot awaitStatus(String id, TripStatus expected) {
        return awaitTrip(id, expected.name(), trip -> trip.status() == expected);
    }

    TripSnapshot awaitHotelChange(String id, String operation, ChangeStatus expected) {
        return awaitTrip(id, "hotel change " + operation + " in " + expected, trip ->
                trip.hotelChange() != null
                        && trip.hotelChange().id().equals(operation)
                        && trip.hotelChange().status() == expected);
    }

    void simulateFailure(String service) throws Exception {
        expect(post(SIMULATION + "/" + service), OK);
    }

    void simulateFlightFailure(Direction direction) throws Exception {
        expect(post(SIMULATION + "/flight").param("direction", direction.name()), OK);
    }

    void simulateCancellationFailures(String step, int count) throws Exception {
        expect(post(SIMULATION + "/{step}/cancel", step).param("count", String.valueOf(count)), OK);
    }

    void simulateTimeout(String step) throws Exception {
        expect(post(SIMULATION + "/{step}/hang", step), OK);
    }

    JsonNode openApi() throws Exception {
        return json.readTree(expect(get("/v3/api-docs"), OK).getResponse().getContentAsByteArray());
    }

    static String newKey() {
        return UUID.randomUUID().toString();
    }

    private TripSnapshot awaitTrip(String id, String description, Predicate<TripSnapshot> matches) {
        return await("Trip " + id + " to reach " + description)
                .atMost(Duration.ofSeconds(25))
                .pollInterval(Duration.ofMillis(100))
                .until(() -> getById(id), matches);
    }

    private MockHttpServletRequestBuilder withJson(MockHttpServletRequestBuilder request, Object body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
    }

    private <T> T read(MockHttpServletRequestBuilder request, HttpStatus expected, Class<T> type) throws Exception {
        return json.readValue(expect(request, expected).getResponse().getContentAsByteArray(), type);
    }
}
