package com.tbank.trips.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Результат обращения к провайдеру бронирования (внутренний DTO)")
public record BookingResult(
        @Schema(description = "Успешно ли выполнена операция") boolean success,
        @Schema(description = "ID бронирования при успехе", nullable = true) String bookingId,
        @Schema(description = "Текст ошибки при неуспехе", nullable = true) String error) {
    public static BookingResult ok(String id)      { return new BookingResult(true, id, null); }
    public static BookingResult fail(String reason){ return new BookingResult(false, null, reason); }
}