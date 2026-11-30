package com.tbank.trips.service;

import com.tbank.trips.domain.StepStatus;
import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import com.tbank.trips.dto.BookingResult;
import com.tbank.trips.dto.CreateTripRequest;
import com.tbank.trips.provider.FlightProvider;
import com.tbank.trips.provider.HotelProvider;
import com.tbank.trips.provider.InsuranceProvider;
import com.tbank.trips.provider.TransferProvider;
import com.tbank.trips.repository.TripOrderRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TripService {

    private final TripOrderRepository repo;
    private final FlightProvider flightProvider;
    private final HotelProvider hotelProvider;
    private final InsuranceProvider insuranceProvider;
    private final TransferProvider transferProvider;

    @Transactional
    public TripOrder createTrip(CreateTripRequest req, String idempotencyKey) {
        // 1. Идемпотентность: если уже есть — вернуть как есть
        Optional<TripOrder> existing = repo.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            log.info("Idempotency hit: {}", idempotencyKey);
            return existing.get();
        }

        // 2. Создаём заказ
        TripOrder order = new TripOrder();
        order.setId(UUID.randomUUID().toString());
        order.setIdempotencyKey(idempotencyKey);
        order.setStatus(TripStatus.IN_PROGRESS);
        order.setFlightStatus(StepStatus.PENDING);
        order.setHotelStatus(StepStatus.PENDING);
        order.setInsuranceStatus(StepStatus.PENDING);
        order.setTransferStatus(StepStatus.PENDING);
        order.setCreatedAt(Instant.now());
        repo.save(order);

        // 3. Авиабилет — если падает сразу, компенсировать нечего
        BookingResult flight = safeBook(() -> flightProvider.book(req), "FLIGHT");
        if (!flight.success()) {
            order.setFlightStatus(StepStatus.FAILED);
            order.setStatus(TripStatus.FAILED);
            order.setFailureReason(flight.error());
            return saveTouched(order);
        }
        order.setFlightBookingId(flight.bookingId());
        order.setFlightStatus(StepStatus.SUCCESS);
        saveTouched(order);

        // 4. Гостиница — при отказе отменяем билет
        BookingResult hotel = safeBook(() -> hotelProvider.book(req), "HOTEL");
        if (!hotel.success()) {
            order.setHotelStatus(StepStatus.FAILED);
            order.setStatus(TripStatus.COMPENSATING);
            order.setFailureReason(hotel.error());
            saveTouched(order);

            compensateFlight(order);

            order.setStatus(TripStatus.FAILED);
            return saveTouched(order);
        }
        order.setHotelBookingId(hotel.bookingId());
        order.setHotelStatus(StepStatus.SUCCESS);
        saveTouched(order);

        // 5. Страховка (опционально)
        if (req.withInsurance()) {
            BookingResult ins = safeBook(() -> insuranceProvider.book(req), "INSURANCE");
            if (!ins.success()) {
                order.setInsuranceStatus(StepStatus.FAILED);
                order.setStatus(TripStatus.COMPENSATING);
                order.setFailureReason(ins.error());
                saveTouched(order);

                compensateHotel(order);
                compensateFlight(order);

                order.setStatus(TripStatus.FAILED);
                return saveTouched(order);
            }
            order.setInsuranceBookingId(ins.bookingId());
            order.setInsuranceStatus(StepStatus.SUCCESS);
        } else {
            order.setInsuranceStatus(StepStatus.CANCELLED); // не запрашивали
        }
        saveTouched(order);

        // 6. Трансфер (опционально)
        if (req.withTransfer()) {
            BookingResult tr = safeBook(() -> transferProvider.book(req), "TRANSFER");
            if (!tr.success()) {
                order.setTransferStatus(StepStatus.FAILED);
                order.setStatus(TripStatus.COMPENSATING);
                order.setFailureReason(tr.error());
                saveTouched(order);

                if (req.withInsurance()) compensateInsurance(order);
                compensateHotel(order);
                compensateFlight(order);

                order.setStatus(TripStatus.FAILED);
                return saveTouched(order);
            }
            order.setTransferBookingId(tr.bookingId());
            order.setTransferStatus(StepStatus.SUCCESS);
        } else {
            order.setTransferStatus(StepStatus.CANCELLED);
        }

        order.setStatus(TripStatus.COMPLETED);
        return saveTouched(order);
    }

    public Optional<TripOrder> findById(String id) {
        return repo.findById(id);
    }

    // --- helpers ---------------------------------------------------------

    private BookingResult safeBook(java.util.concurrent.Callable<BookingResult> call, String tag) {
        try {
            return call.call();
        } catch (Exception e) {
            log.error("[{}] unexpected error", tag, e);
            return BookingResult.fail(tag + " unexpected error: " + e.getMessage());
        }
    }

    private void compensateFlight(TripOrder o) {
        try {
            flightProvider.cancel(o.getFlightBookingId());
            o.setFlightStatus(StepStatus.CANCELLED);
            saveTouched(o);
        } catch (Exception e) {
            log.error("Compensate flight failed", e);
        }
    }
    private void compensateHotel(TripOrder o) { /* same pattern */ }
    private void compensateInsurance(TripOrder o) { /* same pattern */ }

    private TripOrder saveTouched(TripOrder o) {
        o.setUpdatedAt(Instant.now());
        return repo.save(o);
    }
}