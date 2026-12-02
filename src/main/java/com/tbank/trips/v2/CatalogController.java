package com.tbank.trips.v2;

import com.tbank.trips.saga.Orchestrator;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

import static com.tbank.trips.v2.BookingApi.*;

@RestController
@Orchestrator
@RequestMapping("/api/v2/catalog")
@RequiredArgsConstructor
public class CatalogController {
    private final BookingCatalog catalog;

    @GetMapping("/flights")
    public List<FlightOffer> flights(
            @RequestParam String origin, @RequestParam String destination,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "1") int guests) {
        return catalog.flights(origin, destination, date, guests);
    }

    @GetMapping("/hotels")
    public List<HotelOffer> hotels(
            @RequestParam String destination, @RequestParam(defaultValue = "1") int guests,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkInDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOutDate) {
        return catalog.hotels(destination, checkInDate, checkOutDate, guests);
    }

    @GetMapping("/extras")
    public Extras extras() {
        return catalog.extras();
    }
}
