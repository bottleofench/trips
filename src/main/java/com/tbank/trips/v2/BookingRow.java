package com.tbank.trips.v2;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;

@Entity
@Table(name = "trip_order_v2", indexes = @Index(name = "trip_order_v2_deadline_idx", columnList = "next_deadline"))
class BookingRow {
    @Id
    @Column(length = 36)
    String id;

    @Column(nullable = false, unique = true, length = 200)
    String idempotencyKey;

    @Column(nullable = false)
    Instant updatedAt;

    @Column(name = "next_deadline")
    Instant nextDeadline;

    @Column(nullable = false, length = 32_768)
    String stateJson;

    @Version
    private Long version;

    protected BookingRow() {}

    BookingRow(String id, String idempotencyKey) {
        this.id = id;
        this.idempotencyKey = idempotencyKey;
    }
}
