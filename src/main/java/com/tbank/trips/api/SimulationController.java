package com.tbank.trips.api;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.provider.kafka.ProviderWorker;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

@Tag(name = "Simulation", description = "Админ-ручки для имитации сбоев провайдеров (проверка компенсаций)")
@ApiResponse(responseCode = "200", description = "Команда симуляции выполнена")
@ApiResponse(responseCode = "400", description = "Некорректный поставщик, направление или число попыток")
@RestController
@RequestMapping("/api/admin/simulate-fail")
@Profile({"providers", "embedded"})
@RequiredArgsConstructor
public class SimulationController {

    private final ProviderWorker worker;

    @Operation(summary = "Отклонить следующие N бронирований перелёта")
    @PostMapping("/flight")
    void flight(
            @Parameter(description = "Направление, для которого нужно имитировать отказ",
                    schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction,
            @RequestParam(defaultValue = "1") int count) {
        worker.failBook(StepType.FLIGHT, flightDirection(StepType.FLIGHT, direction), count);
    }

    @Operation(summary = "Отклонить следующие N бронирований отеля")
    @PostMapping("/hotel")
    void hotel(@RequestParam(defaultValue = "1") int count) {
        worker.failBook(StepType.HOTEL, null, count);
    }

    @Operation(summary = "Отклонить следующие N оформлений страховки")
    @PostMapping("/insurance")
    void insurance(@RequestParam(defaultValue = "1") int count) {
        worker.failBook(StepType.INSURANCE, null, count);
    }

    @Operation(summary = "Отклонить следующие N бронирований трансфера")
    @PostMapping("/transfer")
    void transfer(@RequestParam(defaultValue = "1") int count) {
        worker.failBook(StepType.TRANSFER, null, count);
    }

    @Operation(summary = "Следующие N отмен (компенсаций) шага упадут")
    @PostMapping("/{step}/cancel")
    void failCancel(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step,
            @Parameter(description = "Направление, только для рейса", schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction,
            @RequestParam(defaultValue = "1") int count) {
        StepType provider = StepType.valueOf(step.toUpperCase(Locale.ROOT));
        worker.failCancel(provider, flightDirection(provider, direction), count);
    }

    @Operation(summary = "Следующие N бронирований шага «зависнут» (ответа не будет)")
    @PostMapping("/{step}/hang")
    void hang(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step,
            @Parameter(description = "Направление, только для рейса", schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction,
            @RequestParam(defaultValue = "1") int count) {
        StepType provider = StepType.valueOf(step.toUpperCase(Locale.ROOT));
        worker.hangBook(provider, flightDirection(provider, direction), count);
    }

    @Operation(summary = "Снять все запланированные сбои выбранного шага или направления рейса")
    @DeleteMapping("/{step}")
    void clearSimulation(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step,
            @Parameter(description = "Направление, только для рейса", schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction) {
        StepType provider = StepType.valueOf(step.toUpperCase(Locale.ROOT));
        worker.clearSimulation(provider, flightDirection(provider, direction));
    }

    @Operation(summary = "Проверить, остались ли запланированные сбои для шага или направления рейса")
    @ApiResponse(responseCode = "200", description = "Состояние симуляции",
            content = @Content(schema = @Schema(implementation = SimulationStatus.class)))
    @GetMapping("/{step}")
    SimulationStatus status(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step,
            @Parameter(description = "Направление, только для рейса", schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction) {
        StepType provider = StepType.valueOf(step.toUpperCase(Locale.ROOT));
        return new SimulationStatus(worker.hasPendingSimulation(provider, flightDirection(provider, direction)));
    }

    record SimulationStatus(boolean active) {}

    private static String flightDirection(StepType step, String direction) {
        if (direction == null) return null;
        if (step != StepType.FLIGHT) throw new IllegalArgumentException("Направление можно указать только для рейса.");
        return Direction.valueOf(direction.toUpperCase(Locale.ROOT)).name();
    }
}
