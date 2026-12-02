package com.tbank.trips.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Отель из каталога. Цена указана за весь период проживания")
public record HotelOffer(
        String id, String name, String destination, String location, int distanceMeters,
        double rating, int reviews, String photoKey, long price) {}
