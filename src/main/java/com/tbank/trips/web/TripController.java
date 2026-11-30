package com.tbank.trips.web;

import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.service.TripService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/trips")
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;

    @PostMapping
    public TripOrder create(@RequestBody CreateTripRequest req,
                            @RequestHeader("Idempotency-Key") String key) {
        return tripService.createTrip(req, key);
    }

    @GetMapping("/{id}")
    public ResponseEntity<TripOrder> get(@PathVariable String id) {
        return tripService.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }
}