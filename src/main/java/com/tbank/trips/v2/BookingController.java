package com.tbank.trips.v2;

import com.tbank.trips.saga.Orchestrator;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import static com.tbank.trips.v2.BookingApi.*;

@RestController
@Orchestrator
@RequestMapping("/api/v2/trips")
@RequiredArgsConstructor
public class BookingController {
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private final BookingService booking;

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot create(@RequestHeader(IDEMPOTENCY_KEY) String key, @RequestBody CreateTrip request) {
        return booking.create(key, request);
    }

    @GetMapping("/{id}")
    public TripSnapshot get(@PathVariable String id) {
        return booking.get(id);
    }

    @GetMapping("/by-key/{key}")
    public TripSnapshot getByKey(@PathVariable String key) {
        return booking.getByKey(key);
    }

    @PutMapping("/{id}/flights/{direction}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot chooseFlight(@PathVariable String id, @PathVariable Direction direction,
                                     @RequestHeader(IDEMPOTENCY_KEY) String key, @RequestBody FlightChoice choice) {
        return booking.chooseFlight(id, key, direction, choice);
    }

    @PutMapping("/{id}/hotel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot chooseHotel(@PathVariable String id, @RequestHeader(IDEMPOTENCY_KEY) String key,
                                    @RequestBody HotelChoice choice) {
        return booking.chooseHotel(id, key, choice);
    }

    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot cancel(@PathVariable String id, @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return booking.cancel(id, key);
    }
}
