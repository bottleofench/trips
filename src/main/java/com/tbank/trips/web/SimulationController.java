package com.tbank.trips.web;

import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Simulation", description = "Админ-ручки для имитации сбоев провайдеров (проверка компенсаций)")
@RestController
@RequestMapping("/api/admin/simulate-fail")
@RequiredArgsConstructor
public class SimulationController {

    private final MockFlightProvider flight;
    private final MockHotelProvider hotel;
    private final MockInsuranceProvider insurance;
    private final MockTransferProvider transfer;

    @Operation(summary = "Следующее бронирование перелёта упадёт")
    @PostMapping("/flight")
    void flight() {
        flight.failNext();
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
}