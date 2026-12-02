package com.tbank.trips.provider.kafka;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.messaging.StepCommand;
import jakarta.persistence.*;

@Entity
@Table(name = "provider_reservation_v2")
class ProviderReservation {
    @Id
    @Column(length = 64)
    String bookingKey;

    @Column(nullable = false, length = 36)
    String orderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    StepType step;

    @Column(length = 200)
    String offerId;

    @Column(length = 200)
    String hotelId;

    @Column(length = 8)
    String flightDirection;

    String bookingId;

    Boolean booked;

    @Column(length = 2000)
    String error;

    boolean cancelled;

    @Version
    private Long version;

    protected ProviderReservation() {}

    ProviderReservation(StepCommand command) {
        this.bookingKey = command.bookingKey();
        this.orderId = command.orderId();
        this.step = command.step();
        if (command.booking() != null) {
            this.offerId = command.booking().offerId();
            this.hotelId = command.booking().hotelId();
            this.flightDirection = command.booking().direction();
        }
    }
}
