package com.tbank.trips.api;

import com.tbank.trips.dto.booking.Extras;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.service.BookingCatalog;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@Tag(name = "Catalog", description = "Тестовый каталог рейсов, отелей и дополнительных услуг")
@RestController
@Orchestrator
@RequestMapping("/api/v2/catalog")
@RequiredArgsConstructor
public class CatalogController {

    private final BookingCatalog catalog;

    @Operation(summary = "Найти рейсы",
            description = "Возвращает предложения по маршруту и дате. Цена рассчитана на всех пассажиров.")
    @ApiResponse(responseCode = "200", description = "Список вариантов перелёта")
    @ApiResponse(responseCode = "400", description = "Некорректные параметры поиска", content = @Content)
    @GetMapping("/flights")
    public List<FlightOffer> flights(
            @Parameter(description = "Код города вылета", example = "OMS") @RequestParam String origin,
            @Parameter(description = "Код города прилёта", example = "MOW") @RequestParam String destination,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "1") int guests) {
        return catalog.flights(origin, destination, date, guests);
    }

    @Operation(summary = "Найти отели",
            description = "Возвращает предложения по городу и датам. Цена рассчитана на весь период и всех гостей.")
    @ApiResponse(responseCode = "200", description = "Список вариантов проживания")
    @ApiResponse(responseCode = "400", description = "Некорректные параметры поиска", content = @Content)
    @GetMapping("/hotels")
    public List<HotelOffer> hotels(
            @Parameter(description = "Код города", example = "MOW") @RequestParam String destination,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkInDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOutDate,
            @RequestParam(defaultValue = "1") int guests) {
        return catalog.hotels(destination, checkInDate, checkOutDate, guests);
    }

    @Operation(summary = "Получить цены страховки и трансфера")
    @ApiResponse(responseCode = "200", description = "Цены и код валюты")
    @GetMapping("/extras")
    public Extras extras() {
        return catalog.extras();
    }
}
