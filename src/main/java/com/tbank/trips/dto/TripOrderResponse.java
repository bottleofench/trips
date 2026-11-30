package com.tbank.trips.dto;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;

@Schema(description = "Заказ на поездку и состояние каждого шага саги")
public record TripOrderResponse(

        @Schema(description = "Идентификатор заказа", example = "c1f4b2a0-8d57-4f3e-9a52-6b1d2c7e9a10")
        String id,

        @Schema(description = "Ключ идемпотентности, с которым создан заказ",
                example = "7b0e5a0c-3a39-4c1f-8f0e-0d6c3d3a1f11")
        String idempotencyKey,

        @Schema(description = "Общий статус заказа")
        TripStatus status,

        @Schema(description = "ID бронирования перелёта у провайдера", example = "FLT-10293",
                nullable = true)
        String flightBookingId,
        @Schema(description = "Статус шага «перелёт»")
        StepStatus flightStatus,

        @Schema(description = "ID бронирования отеля у провайдера", example = "HTL-55871",
                nullable = true)
        String hotelBookingId,
        @Schema(description = "Статус шага «отель»")
        StepStatus hotelStatus,

        @Schema(description = "ID страхового полиса; null, если страховка не заказана или шаг не выполнен",
                example = "INS-7741", nullable = true)
        String insuranceBookingId,
        @Schema(description = "Статус шага «страховка»")
        StepStatus insuranceStatus,

        @Schema(description = "ID бронирования трансфера; null, если трансфер не заказан или шаг не выполнен",
                example = "TRF-3380", nullable = true)
        String transferBookingId,
        @Schema(description = "Статус шага «трансфер»")
        StepStatus transferStatus,

        @Schema(description = "Причина сбоя, если сага завершилась неуспешно",
                example = "Hotel provider unavailable", nullable = true)
        String failureReason,

        @Schema(description = "Время создания заказа", example = "2026-11-30T12:00:00Z")
        Instant createdAt,

        @Schema(description = "Время последнего обновления", example = "2026-11-30T12:00:03Z")
        Instant updatedAt
) {
    public static TripOrderResponse from(TripOrder order) {
        return new TripOrderResponse(
                order.getId(),
                order.getIdempotencyKey(),
                order.getStatus(),
                order.getFlightBookingId(),
                order.getFlightStatus(),
                order.getHotelBookingId(),
                order.getHotelStatus(),
                order.getInsuranceBookingId(),
                order.getInsuranceStatus(),
                order.getTransferBookingId(),
                order.getTransferStatus(),
                order.getFailureReason(),
                order.getCreatedAt(),
                order.getUpdatedAt()
        );
    }
}