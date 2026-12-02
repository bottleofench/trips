package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Новое предложение перелёта")
public record FlightChoice(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String flightId) {}
