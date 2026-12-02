package com.tbank.trips.saga.booking;

import com.tbank.trips.domain.booking.BookingReceipt;
import com.tbank.trips.domain.booking.BookingRow;
import com.tbank.trips.domain.booking.Direction;
import com.tbank.trips.domain.booking.StepStatus;
import com.tbank.trips.domain.booking.TripStatus;
import com.tbank.trips.domain.booking.TripType;
import com.tbank.trips.dto.booking.CreateTrip;
import com.tbank.trips.dto.booking.FlightChoice;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelChoice;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.dto.booking.HotelStay;
import com.tbank.trips.dto.booking.TripSnapshot;
import com.tbank.trips.exception.InvalidOrderStateException;
import com.tbank.trips.exception.OrderNotFoundException;
import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.repository.BookingReceiptRepository;
import com.tbank.trips.repository.BookingRepository;
import com.tbank.trips.saga.Orchestrator;
import com.tbank.trips.service.BookingCatalog;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.tbank.trips.saga.booking.BookingState.Reservation;

@Service
@Orchestrator
public class BookingService {
    private final BookingRepository bookings;
    private final BookingReceiptRepository receipts;
    private final BookingCatalog catalog;
    private final BookingWorkflow workflow;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;

    public BookingService(BookingRepository bookings, BookingReceiptRepository receipts, BookingCatalog catalog,
                          BookingWorkflow workflow, ObjectMapper json, PlatformTransactionManager transactionManager) {
        this.bookings = bookings;
        this.receipts = receipts;
        this.catalog = catalog;
        this.workflow = workflow;
        this.json = json;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public TripSnapshot create(String key, CreateTrip request) {
        return write(key, null, "CREATE", request, () -> createState(request), workflow::start);
    }

    public TripSnapshot get(String id) {
        return snapshot(bookings.findById(id).orElseThrow(() -> new OrderNotFoundException(id)), null);
    }

    public TripSnapshot getByKey(String key) {
        return snapshot(bookings.findByIdempotencyKey(key).orElseThrow(() -> new OrderNotFoundException(key)), null);
    }

    public TripSnapshot chooseFlight(String id, String key, Direction direction, FlightChoice choice) {
        return write(key, id, "FLIGHT_" + direction, choice, null, trip -> {
            boolean outbound = direction == Direction.OUTBOUND;
            var reservation = outbound ? trip.outbound : trip.inbound;
            if (trip.status != TripStatus.WAITING_FOR_FLIGHT || reservation.status != StepStatus.FAILED) {
                throw conflict("Trip is not waiting for a flight in direction " + direction);
            }
            var offer = catalog.flight(choice.flightId(), outbound ? trip.origin : trip.destination,
                    outbound ? trip.destination : trip.origin,
                    outbound ? trip.departureDate : trip.returnDate, trip.guests);

            if (outbound) {
                if (trip.inbound.confirmed()) {
                    validateConnection(offer, trip.returnOffer);
                } else if (trip.tripType == TripType.ROUND_TRIP && catalog
                        .flights(trip.destination, trip.origin, trip.returnDate, trip.guests).stream()
                        .noneMatch(candidate -> connects(offer, candidate))) {
                    throw new IllegalArgumentException("No return flight departs after the selected outbound arrives");
                }
                validateStay(trip.hotelStay, offer, trip.returnDate);
            } else if (trip.outbound.confirmed()) {
                validateConnection(trip.outboundOffer, offer);
            } else if (catalog.flights(trip.origin, trip.destination, trip.departureDate, trip.guests).stream()
                    .noneMatch(candidate -> connects(candidate, offer)
                            && (trip.hotelStay == null || !candidate.arrivalDate().isAfter(trip.hotelStay.checkInDate())))) {
                throw new IllegalArgumentException("No compatible outbound flight arrives before the selected return departs");
            }
            workflow.reselectFlight(trip, direction, offer);
        });
    }

    public TripSnapshot chooseHotel(String id, String key, HotelChoice choice) {
        return write(key, id, "HOTEL", choice, null, trip -> {
            boolean initialChoice = trip.status == TripStatus.WAITING_FOR_HOTEL;
            if (!initialChoice && trip.status != TripStatus.COMPLETED) {
                throw conflict("Trip is not ready to change its hotel");
            }
            if (trip.changesRequireResolution()) {
                throw conflict("The previous hotel change is unresolved");
            }

            String hotelId = choice.hotelId();
            HotelOffer offer = hotelId == null ? null : catalog.hotel(hotelId, trip.destination, trip.hotelStay, trip.guests);
            if (initialChoice) {
                workflow.reselectInitialHotel(trip, offer);
                return;
            }
            if (trip.hotelOffer == null && offer == null) return;
            if (offer != null && trip.hotelOffer != null && trip.hotelOffer.id().equals(offer.id())) return;

            workflow.changeHotel(trip, offer, catalog.extras().transfer());
        });
    }

    public TripSnapshot cancel(String id, String key) {
        return write(key, id, "CANCEL", null, null, trip -> {
            if (trip.changesRequireResolution()) {
                throw conflict("Hotel change must finish before cancelling the trip");
            }
            switch (trip.status) {
                case COMPENSATING, COMPENSATION_FAILED, FAILED, CANCELLED -> { }
                default -> workflow.cancelTrip(trip);
            }
        });
    }

    public void onReply(StepReply reply) {
        transaction.executeWithoutResult(ignored -> bookings.lockById(reply.orderId()).ifPresent(row -> {
            var trip = read(row);
            if (workflow.onReply(trip, reply)) store(row, trip);
        }));
    }

    List<String> findDue(Instant now) {
        return bookings.findDue(now, PageRequest.of(0, 100));
    }

    void processDue(String id, Instant now) {
        transaction.executeWithoutResult(ignored -> bookings.lockById(id).ifPresent(row -> {
            if (row.getNextDeadline() == null || row.getNextDeadline().isAfter(now)) return;
            var trip = read(row);
            if (workflow.onDeadline(trip, now)) store(row, trip);
        }));
    }

    private TripSnapshot write(String key, String orderId, String operation, Object payload,
                               Supplier<BookingState> initializer, Consumer<BookingState> apply) {
        validateKey(key);
        String fingerprint = fingerprint(payload);
        try {
            return transaction.execute(ignored -> {
                var previous = receipts.findById(key).orElse(null);
                if (previous != null) return replay(previous, orderId, operation, fingerprint);

                BookingRow row;
                BookingState trip;
                if (orderId == null) {
                    trip = initializer.get();
                    row = new BookingRow(trip.orderId, key);
                } else {
                    row = bookings.lockById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
                    previous = receipts.findById(key).orElse(null);
                    if (previous != null) return replay(previous, orderId, operation, fingerprint);
                    trip = read(row);
                }

                // The unique receipt resolves same-key requests even when different application instances race.
                var receipt = receipts.saveAndFlush(new BookingReceipt(key, row.getId(), operation, fingerprint));
                String previousChange = trip.hotelChange == null ? null : trip.hotelChange.id;
                apply.accept(trip);
                if (trip.hotelChange != null && !Objects.equals(previousChange, trip.hotelChange.id)) {
                    receipt.recordOperationId(trip.hotelChange.id);
                }
                store(row, trip);
                return trip.snapshot(row.getIdempotencyKey(), row.getUpdatedAt(), receipt.getOperationId());
            });
        } catch (DataIntegrityViolationException race) {
            var receipt = receipts.findById(key).orElseThrow(() -> race);
            return replay(receipt, orderId, operation, fingerprint);
        }
    }

    private TripSnapshot replay(BookingReceipt receipt, String orderId, String operation, String fingerprint) {
        if (!receipt.matches(orderId, operation, fingerprint)) {
            throw conflict("Idempotency-Key has already been used for a different request");
        }
        return snapshot(bookings.findById(receipt.getOrderId())
                .orElseThrow(() -> new OrderNotFoundException(receipt.getOrderId())), receipt.getOperationId());
    }

    private BookingState createState(CreateTrip request) {
        if (request == null || request.tripType() == null) throw new IllegalArgumentException("Trip type is required");
        var trip = new BookingState();
        trip.orderId = UUID.randomUUID().toString();
        trip.tripType = request.tripType();
        trip.origin = catalog.cityCode(request.origin());
        trip.destination = catalog.cityCode(request.destination());
        trip.departureDate = request.departureDate();
        trip.returnDate = request.returnDate();
        trip.guests = request.guests();

        trip.outboundOffer = catalog.flight(request.outboundFlightId(), trip.origin, trip.destination,
                trip.departureDate, trip.guests);
        trip.outbound = Reservation.requested(trip.outboundOffer.id(), trip.outboundOffer.price());
        if (trip.tripType == TripType.ROUND_TRIP) {
            if (trip.returnDate == null || trip.returnDate.isBefore(trip.departureDate)) {
                throw new IllegalArgumentException("Return date must be on or after the departure date");
            }
            trip.returnOffer = catalog.flight(request.returnFlightId(), trip.destination, trip.origin,
                    trip.returnDate, trip.guests);
            validateConnection(trip.outboundOffer, trip.returnOffer);
            trip.inbound = Reservation.requested(trip.returnOffer.id(), trip.returnOffer.price());
        } else {
            if (request.returnDate() != null || request.returnFlightId() != null) {
                throw new IllegalArgumentException("One-way trips cannot include a return flight");
            }
            trip.inbound = Reservation.skipped();
        }

        if (request.hotel() != null) {
            var hotel = request.hotel();
            trip.hotelStay = new HotelStay(hotel.checkInDate(), hotel.checkOutDate());
            trip.hotelOffer = catalog.hotel(hotel.hotelId(), trip.destination, trip.hotelStay, trip.guests);
            validateStay(trip.hotelStay, trip.outboundOffer, trip.returnDate);
            trip.hotel = Reservation.requested(trip.hotelOffer.id(), trip.hotelOffer.price());
        } else {
            if (request.withTransfer()) throw new IllegalArgumentException("Airport transfer requires a hotel");
            trip.hotel = Reservation.skipped();
        }
        var extras = catalog.extras();
        trip.insurance = request.withInsurance()
                ? Reservation.requested(null, extras.insurance()) : Reservation.skipped();
        trip.transfer = request.withTransfer()
                ? Reservation.requested(trip.hotelOffer.id(), extras.transfer()) : Reservation.skipped();
        return trip;
    }

    private static void validateStay(HotelStay stay, FlightOffer outbound, LocalDate returnDate) {
        if (stay == null) return;
        if (stay.checkInDate().isBefore(outbound.arrivalDate())) {
            throw new IllegalArgumentException("Hotel check-in cannot be before arrival");
        }
        if (returnDate != null && stay.checkOutDate().isAfter(returnDate)) {
            throw new IllegalArgumentException("Hotel check-out cannot be after the return departure date");
        }
    }

    private static void validateConnection(FlightOffer outbound, FlightOffer inbound) {
        if (!connects(outbound, inbound)) throw new IllegalArgumentException("Return flight must depart after arrival");
    }

    private static boolean connects(FlightOffer outbound, FlightOffer inbound) {
        var arrival = LocalDateTime.of(outbound.arrivalDate(), LocalTime.parse(outbound.arrivalTime()));
        var departure = LocalDateTime.of(inbound.date(), LocalTime.parse(inbound.departureTime()));
        return departure.isAfter(arrival);
    }

    private BookingState read(BookingRow row) {
        return json.readValue(row.getStateJson(), BookingState.class);
    }

    private TripSnapshot snapshot(BookingRow row, String operationId) {
        return read(row).snapshot(row.getIdempotencyKey(), row.getUpdatedAt(), operationId);
    }

    private void store(BookingRow row, BookingState trip) {
        row.updateState(json.writeValueAsString(trip), Instant.now(), trip.nextDeadline());
        bookings.save(row);
    }

    private String fingerprint(Object payload) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(payload));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static void validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > 200) {
            throw new IllegalArgumentException("Idempotency-Key must contain 1 to 200 characters");
        }
    }

    private static InvalidOrderStateException conflict(String detail) {
        return new InvalidOrderStateException(detail);
    }
}
