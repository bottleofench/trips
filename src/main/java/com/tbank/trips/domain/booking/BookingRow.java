package com.tbank.trips.domain.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;

import java.time.Instant;

@Entity
@Table(name = "trip_order_v2", indexes = @Index(name = "trip_order_v2_deadline_idx", columnList = "next_deadline"))
@Getter
public class BookingRow {
    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, unique = true, length = 200)
    private String idempotencyKey;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(name = "next_deadline")
    private Instant nextDeadline;

    @Column(nullable = false, length = 32_768)
    private String stateJson;

    @Version
    private Long version;

    protected BookingRow() {}

    public BookingRow(String id, String idempotencyKey) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
    }

    public void updateState(String stateJson, Instant updatedAt, Instant nextDeadline) {
        this.stateJson = stateJson;
        this.updatedAt = updatedAt;
        this.nextDeadline = nextDeadline;
    }
}
