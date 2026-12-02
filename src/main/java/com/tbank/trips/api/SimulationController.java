package com.tbank.trips.api;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.provider.kafka.ProviderWorker;
import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

@Tag(name = "Simulation", description = "Админ-ручки для имитации сбоев провайдеров (проверка компенсаций)")
@ApiResponse(responseCode = "200", description = "Симуляция включена")
@RestController
@RequestMapping("/api/admin/simulate-fail")
@Profile({"providers", "embedded"})
@RequiredArgsConstructor
public class SimulationController {

    private final ProviderWorker worker;
    private final MockFlightProvider flight;
    private final MockHotelProvider hotel;
    private final MockInsuranceProvider insurance;
    private final MockTransferProvider transfer;

    @Operation(summary = "Следующее бронирование перелёта упадёт")
    @PostMapping("/flight")
    void flight(
            @Parameter(description = "Направление, для которого нужно имитировать отказ",
                    schema = @Schema(implementation = Direction.class))
            @RequestParam(required = false) String direction) {
        if (direction == null) {
            flight.failNext();
        } else {
            var flightDirection = Direction.valueOf(direction.toUpperCase(Locale.ROOT));
            worker.failFlight(flightDirection.name());
        }
    }

    @Operation(summary = "Следующее бронирование отеля упадёт")
    @PostMapping("/hotel")
    void hotel() {
        hotel.failNext();
    }

    @Operation(summary = "Следующее оформление страховки упадёт")
    @PostMapping("/insurance")
    void insurance() {
        insurance.failNext();
    }

    @Operation(summary = "Следующее бронирование трансфера упадёт")
    @PostMapping("/transfer")
    void transfer() {
        transfer.failNext();
    }

    @Operation(summary = "Следующие N отмен (компенсаций) шага упадут")
    @PostMapping("/{step}/cancel")
    void failCancel(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step, @RequestParam(defaultValue = "1") int count) {
        worker.failCancel(StepType.valueOf(step.toUpperCase(Locale.ROOT)), count);
    }

    @Operation(summary = "Следующие N бронирований шага «зависнут» (ответа не будет)")
    @PostMapping("/{step}/hang")
    void hang(
            @Parameter(description = "Шаг бронирования", schema = @Schema(implementation = StepType.class))
            @PathVariable String step, @RequestParam(defaultValue = "1") int count) {
        worker.hangBook(StepType.valueOf(step.toUpperCase(Locale.ROOT)), count);
    }
}
