package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;

@Schema(description = "Даты проживания")
public record HotelStay(LocalDate checkInDate, LocalDate checkOutDate) {}
