package com.tbank.trips.dto.booking;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Выбор нового отеля или отказ от проживания")
public record HotelChoice(
        @JsonProperty(required = true)
        @Schema(description = "ID нового отеля. Передайте null для отказа от проживания",
                requiredMode = Schema.RequiredMode.REQUIRED, types = {"string", "null"})
        String hotelId) {}
