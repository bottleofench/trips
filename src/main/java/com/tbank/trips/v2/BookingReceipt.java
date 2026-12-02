package com.tbank.trips.v2;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.util.Objects;

@Entity
@Table(name = "trip_request_v2")
class BookingReceipt {
    @Id
    @Column(length = 200)
    String idempotencyKey;

    @Column(nullable = false, length = 36)
    String orderId;

    @Column(nullable = false, length = 32)
    String operation;

    @Column(nullable = false, length = 64)
    String fingerprint;

    @Column(length = 36)
    String operationId;

    @Version
    private Long version;

    protected BookingReceipt() {}

    BookingReceipt(String idempotencyKey, String orderId, String operation, String fingerprint) {
        this.idempotencyKey = idempotencyKey;
        this.orderId = orderId;
        this.operation = operation;
        this.fingerprint = fingerprint;
    }

    boolean matches(String requestedOrder, String requestedOperation, String requestedFingerprint) {
        return (requestedOrder == null || Objects.equals(orderId, requestedOrder))
                && operation.equals(requestedOperation) && fingerprint.equals(requestedFingerprint);
    }
}
