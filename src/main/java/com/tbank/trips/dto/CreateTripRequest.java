package com.tbank.trips.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "Параметры создания поездки")
public record CreateTripRequest(

        @Schema(description = "Город или код вылета", example = "HEL",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String origin,

        @Schema(description = "Город или код назначения", example = "IST",
                requiredMode = Schema.RequiredMode.REQUIRED)
        String destination,

        @Schema(description = "Дата вылета", example = "2026-12-20", type = "string", format = "date",
                requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate departureDate,

        @Schema(description = "Дата возвращения, не раньше даты вылета", example = "2026-12-27",
                type = "string", format = "date", requiredMode = Schema.RequiredMode.REQUIRED)
        LocalDate returnDate,

        @Schema(description = "Количество гостей", example = "2", minimum = "1",
                requiredMode = Schema.RequiredMode.REQUIRED)
        int guests,

        @Schema(description = "Оформить страховку", example = "true", defaultValue = "false")
        boolean withInsurance,

        @Schema(description = "Заказать трансфер", example = "true", defaultValue = "false")
        boolean withTransfer
) {
    public void validate() {
        if (origin == null || origin.isBlank()) {
            throw new IllegalArgumentException("origin must not be blank");
        }
        if (destination == null || destination.isBlank()) {
            throw new IllegalArgumentException("destination must not be blank");
        }
        if (departureDate == null || returnDate == null) {
            throw new IllegalArgumentException("departureDate and returnDate are required");
        }
        if (returnDate.isBefore(departureDate)) {
            throw new IllegalArgumentException("returnDate must not be before departureDate");
        }
        if (guests <= 0) {
            throw new IllegalArgumentException("guests must be greater than 0");
        }
    }
}