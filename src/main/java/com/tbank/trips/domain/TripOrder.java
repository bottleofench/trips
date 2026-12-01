package com.tbank.trips.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Entity
@Table(name = "trip_order",
        uniqueConstraints = @UniqueConstraint(columnNames = "idempotency_key"))
@Getter
@Setter
@NoArgsConstructor
public class TripOrder {

    @Id
    private String id;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING) private TripStatus status;

    private String flightBookingId;
    @Enumerated(EnumType.STRING) private StepStatus flightStatus;

    private String hotelBookingId;
    @Enumerated(EnumType.STRING) private StepStatus hotelStatus;

    private String insuranceBookingId;
    @Enumerated(EnumType.STRING) private StepStatus insuranceStatus;

    private String transferBookingId;
    @Enumerated(EnumType.STRING) private StepStatus transferStatus;

    @Column(nullable = false)
    private int hotelAttempt;      // 0 = основной отель, 1 = ":hotel-alt"

    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;
    private int compensationAttempts;
    @Version
    private Long version;

    @Lob
    @Column(name = "request_json", columnDefinition = "CLOB")
    private String requestJson;

    public StepStatus statusOf(StepType s) {
        return switch (s) {
            case FLIGHT -> flightStatus; case HOTEL -> hotelStatus;
            case INSURANCE -> insuranceStatus; case TRANSFER -> transferStatus;
        };
    }
    public void markStep(StepType s, StepStatus v) {
        switch (s) {
            case FLIGHT -> flightStatus = v; case HOTEL -> hotelStatus = v;
            case INSURANCE -> insuranceStatus = v; case TRANSFER -> transferStatus = v;
        }
    }
    public String bookingIdOf(StepType s) {
        return switch (s) {
            case FLIGHT -> flightBookingId; case HOTEL -> hotelBookingId;
            case INSURANCE -> insuranceBookingId; case TRANSFER -> transferBookingId;
        };
    }
    public void bindBooking(StepType s, String id) {
        switch (s) {
            case FLIGHT -> flightBookingId = id; case HOTEL -> hotelBookingId = id;
            case INSURANCE -> insuranceBookingId = id; case TRANSFER -> transferBookingId = id;
        }
    }
}