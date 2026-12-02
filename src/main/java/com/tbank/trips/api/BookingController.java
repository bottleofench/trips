package com.tbank.trips.api;

import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.dto.booking.CreateTrip;
import com.tbank.trips.dto.booking.FlightChoice;
import com.tbank.trips.dto.booking.HotelChoice;
import com.tbank.trips.dto.booking.TripSnapshot;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.saga.booking.BookingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Trips", description = "Создание, просмотр и изменение заказа")
@RestController
@Orchestrator
@RequestMapping("/api/v2/trips")
@RequiredArgsConstructor
public class BookingController {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final BookingService booking;

    @Operation(summary = "Создать заказ",
            description = "Выберите предложения в каталоге и отправьте их ID. Повтор с тем же ключом "
                    + "и телом возвращает текущий снимок того же заказа.")
    @ApiResponse(responseCode = "202", description = "Заказ принят на бронирование")
    @ApiResponse(responseCode = "400", description = "Некорректный запрос или ключ", content = @Content)
    @ApiResponse(responseCode = "409", description = "Ключ использован для другого запроса", content = @Content)
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot create(
            @Parameter(description = "Уникальный ключ запроса", schema = @Schema(minLength = 1, maxLength = 200))
            @RequestHeader(IDEMPOTENCY_KEY) String key,
            @RequestBody CreateTrip request) {
        return booking.create(key, request);
    }

    @Operation(summary = "Получить заказ по ID",
            description = "Возвращает актуальный статус заказа и номера подтверждённых броней.")
    @ApiResponse(responseCode = "200", description = "Заказ найден")
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @GetMapping("/{id}")
    public TripSnapshot get(@PathVariable String id) {
        return booking.get(id);
    }

    @Operation(summary = "Получить заказ по ключу создания")
    @ApiResponse(responseCode = "200", description = "Заказ найден")
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @GetMapping("/by-key/{key}")
    public TripSnapshot getByKey(@PathVariable String key) {
        return booking.getByKey(key);
    }

    @Operation(summary = "Выбрать другой рейс",
            description = "В заказе со статусом WAITING_FOR_FLIGHT можно заменить любой рейс со статусом FAILED.")
    @ApiResponse(responseCode = "202", description = "Выбор принят")
    @ApiResponse(responseCode = "400", description = "Вариант рейса не подходит для заказа", content = @Content)
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @ApiResponse(responseCode = "409", description = "Конфликт состояния заказа или ключа", content = @Content)
    @PutMapping("/{id}/flights/{direction}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot chooseFlight(
            @PathVariable String id,
            @PathVariable Direction direction,
            @Parameter(description = "Уникальный ключ запроса", schema = @Schema(minLength = 1, maxLength = 200))
            @RequestHeader(IDEMPOTENCY_KEY) String key,
            @RequestBody FlightChoice choice) {
        return booking.chooseFlight(id, key, direction, choice);
    }

    @Operation(summary = "Заменить отель или отказаться от проживания",
            description = "Передайте ID нового отеля или hotelId равный null для отказа от проживания. "
                    + "Ход замены подтверждённого отеля отображается в hotelChange.")
    @ApiResponse(responseCode = "202", description = "Выбор принят")
    @ApiResponse(responseCode = "400", description = "Вариант отеля не подходит для заказа", content = @Content)
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @ApiResponse(responseCode = "409", description = "Конфликт состояния заказа или ключа", content = @Content)
    @PutMapping("/{id}/hotel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot chooseHotel(
            @PathVariable String id,
            @Parameter(description = "Уникальный ключ запроса", schema = @Schema(minLength = 1, maxLength = 200))
            @RequestHeader(IDEMPOTENCY_KEY) String key,
            @RequestBody HotelChoice choice) {
        return booking.chooseHotel(id, key, choice);
    }

    @Operation(summary = "Отменить поездку целиком",
            description = "Запускает отмену броней. Итоговый статус можно получить при чтении заказа.")
    @ApiResponse(responseCode = "202", description = "Запрос отмены принят")
    @ApiResponse(responseCode = "400", description = "Некорректный ключ запроса", content = @Content)
    @ApiResponse(responseCode = "404", description = "Заказ не найден", content = @Content)
    @ApiResponse(responseCode = "409", description = "Конфликт состояния заказа или ключа", content = @Content)
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TripSnapshot cancel(
            @PathVariable String id,
            @Parameter(description = "Уникальный ключ запроса", schema = @Schema(minLength = 1, maxLength = 200))
            @RequestHeader(IDEMPOTENCY_KEY) String key) {
        return booking.cancel(id, key);
    }
}
