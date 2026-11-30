package com.tbank.trips.web;

import com.tbank.trips.provider.mock.MockFlightProvider;
import com.tbank.trips.provider.mock.MockHotelProvider;
import com.tbank.trips.provider.mock.MockInsuranceProvider;
import com.tbank.trips.provider.mock.MockTransferProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/simulate-fail")
@RequiredArgsConstructor
public class SimulationController {

    private final MockFlightProvider flight;
    private final MockHotelProvider hotel;
    private final MockInsuranceProvider insurance;
    private final MockTransferProvider transfer;

    @PostMapping("/flight")    void flight()    { flight.failNext(); }
    @PostMapping("/hotel")     void hotel()     { hotel.failNext(); }
    @PostMapping("/insurance") void insurance() { insurance.failNext(); }
    @PostMapping("/transfer")  void transfer()  { transfer.failNext(); }
}