package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Цены страховки и трансфера в рублях")
public record Extras(long insurance, long transfer, String currency) {}
