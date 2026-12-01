package com.tbank.trips.api;

import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.dto.TripOrderResponse;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.service.TripService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Trips", description = "Создание и просмотр заказов на поездку")
@RestController
@RequestMapping("/api/trips")
@Orchestrator
@RequiredArgsConstructor
public class TripController {

    private final TripService tripService;

    @Operation(summary = "Создать поездку",
            description = "Запускает сагу бронирования. Повторный запрос с тем же Idempotency-Key "
                    + "вернёт уже существующий заказ.")
    @ApiResponse(responseCode = "202", description = "Заказ создан (или найден по ключу идемпотентности)")
    @ApiResponse(responseCode = "400", description = "Некорректные параметры запроса")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripOrderResponse create(
            @RequestBody CreateTripRequest req,
            @Parameter(description = "Уникальный ключ идемпотентности, например UUID",
                    example = "7b0e5a0c-3a39-4c1f-8f0e-0d6c3d3a1f11")
            @RequestHeader("Idempotency-Key") String key) {
        return TripOrderResponse.from(tripService.createTrip(req, key));
    }

    @Operation(summary = "Получить заказ по id")
    @ApiResponse(responseCode = "202", description = "Заказ найден")
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @io.swagger.v3.oas.annotations.media.Content)
    @GetMapping("/{id}")
    public ResponseEntity<TripOrderResponse> get(@PathVariable String id) {
        return tripService.findById(id)
                .map(TripOrderResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @Operation(summary = "Получить заказ по ключу идемпотентности")
    @ApiResponse(responseCode = "202", description = "Заказ найден")
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @io.swagger.v3.oas.annotations.media.Content)
    @GetMapping("/by-key/{key}")
    public ResponseEntity<TripOrderResponse> getByKey(@PathVariable String key) {
        return tripService.findByIdempotencyKey(key)
                .map(TripOrderResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @Operation(summary = "Список всех заказов")
    @GetMapping
    public List<TripOrderResponse> list() {
        return tripService.findAll().stream()
                .map(TripOrderResponse::from)
                .toList();
    }

    @Operation(summary = "Отменить поездку",
            description = "Отменяет подтверждённый заказ: выполняет компенсации в обратном порядке. "
                    + "Повторный вызов для заказа, который уже отменяется или отменён, возвращает его текущее состояние.")
    @ApiResponse(responseCode = "202", description = "Отмена выполнена или уже выполняется")
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @ApiResponse(responseCode = "409", description = "Из текущего статуса заказ отменить нельзя", content = @Content)
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripOrderResponse cancel(@PathVariable String id) {
        return TripOrderResponse.from(tripService.cancel(id));
    }
}