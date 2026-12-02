package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "Отель и даты проживания")
public record HotelSelection(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String hotelId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate checkInDate,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) LocalDate checkOutDate) {}
