package com.tbank.trips.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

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

    private String failureReason;
    private Instant createdAt;
    private Instant updatedAt;
    private int compensationAttempts;
    @Version
    private Long version;

    @Lob
    @Column(name = "request_json", columnDefinition = "CLOB")
    private String requestJson;
}