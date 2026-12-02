package com.tbank.trips.domain.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;

import java.util.Objects;

@Entity
@Table(name = "trip_request_v2")
public class BookingReceipt {
    @Id
    @Column(length = 200)
    private String idempotencyKey;

    @Column(nullable = false, length = 36)
    @Getter
    private String orderId;

    @Column(nullable = false, length = 32)
    private String operation;

    @Column(nullable = false, length = 64)
    private String fingerprint;

    @Column(length = 36)
    @Getter
    private String operationId;

    @Version
    private Long version;

    protected BookingReceipt() {}

    public BookingReceipt(String idempotencyKey, String orderId, String operation, String fingerprint) {
        this.idempotencyKey = idempotencyKey;
        this.orderId = orderId;
        this.operation = operation;
        this.fingerprint = fingerprint;
    }

    public void recordOperationId(String operationId) {
        this.operationId = operationId;
    }

    public boolean matches(String requestedOrder, String requestedOperation, String requestedFingerprint) {
        return (requestedOrder == null || Objects.equals(orderId, requestedOrder))
                && operation.equals(requestedOperation) && fingerprint.equals(requestedFingerprint);
    }
}
