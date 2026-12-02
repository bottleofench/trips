package com.tbank.trips.dto.booking;

import com.tbank.trips.domain.booking.TripType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "Запрос на оформление поездки по выбранным предложениям")
public record CreateTrip(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) TripType tripType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String origin,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String destination,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate departureDate,
        LocalDate returnDate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int guests,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String outboundFlightId,
        String returnFlightId,
        HotelSelection hotel,
        boolean withInsurance,
        boolean withTransfer) {}
