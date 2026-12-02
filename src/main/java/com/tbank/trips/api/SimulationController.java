package com.tbank.trips.api;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.provider.kafka.ProviderWorker;
import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import com.tbank.trips.v2.BookingApi.Direction;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;

@Tag(name = "Simulation", description = "Админ-ручки для имитации сбоев провайдеров (проверка компенсаций)")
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
    void flight(@RequestParam(required = false) String direction) {
        if (direction == null) {
            flight.failNext();
        } else {
            var flightDirection = Direction.valueOf(direction.toUpperCase(Locale.ROOT));
            worker.failFlight(flightDirection.name());
        }
    }

    @Operation(summary = "Следующее бронирование отеля упадёт")
    @PostMapping("/hotel")
    void hotel()     {
        hotel.failNext();
    }

    @Operation(summary = "Следующее оформление страховки упадёт")
    @PostMapping("/insurance")
    void insurance() {
        insurance.failNext();
    }

    @Operation(summary = "Следующее бронирование трансфера упадёт")
    @PostMapping("/transfer")
    void transfer()  {
        transfer.failNext();
    }

    @Operation(summary = "Следующие N отмен (компенсаций) шага упадут")
    @PostMapping("/{step}/cancel")
    void failCancel(@PathVariable String step, @RequestParam(defaultValue = "1") int count) {
        worker.failCancel(StepType.valueOf(step.toUpperCase(Locale.ROOT)), count);
    }

    @Operation(summary = "Следующие N бронирований шага «зависнут» (ответа не будет)")
    @PostMapping("/{step}/hang")
    void hang(@PathVariable String step, @RequestParam(defaultValue = "1") int count) {
        worker.hangBook(StepType.valueOf(step.toUpperCase(Locale.ROOT)), count);
    }
}