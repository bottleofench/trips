package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "Рейс из каталога. Цена указана на всех пассажиров")
public record FlightOffer(
        String id, String origin, String destination, LocalDate date, LocalDate arrivalDate,
        String departureTime, String arrivalTime, String departureAirport, String arrivalAirport,
        String airline, String flightNumber, int durationMinutes, long price) {}
