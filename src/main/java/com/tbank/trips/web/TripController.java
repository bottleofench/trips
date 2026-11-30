package com.tbank.trips.web;

import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.dto.TripOrderResponse;
import com.tbank.trips.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;

    @PostMapping
    public TripOrderResponse create(@RequestBody CreateTripRequest req,
                                    @RequestHeader("Idempotency-Key") String key) {
        return TripOrderResponse.from(tripService.createTrip(req, key));
    }

    @GetMapping("/{id}")
    public ResponseEntity<TripOrderResponse> get(@PathVariable String id) {
        return tripService.findById(id)
                .map(TripOrderResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/by-key/{key}")
    public ResponseEntity<TripOrderResponse> getByKey(@PathVariable String key) {
        return tripService.findByIdempotencyKey(key)
                .map(TripOrderResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping
    public List<TripOrderResponse> list() {
        return tripService.findAll().stream()
                .map(TripOrderResponse::from)
                .toList();
    }
}