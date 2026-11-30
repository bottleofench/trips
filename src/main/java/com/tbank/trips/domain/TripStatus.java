package com.tbank.trips.domain;

public enum TripStatus {
    IN_PROGRESS,   // процесс идёт
    COMPLETED,     // всё подтверждено
    FAILED,        // отказ + все компенсации выполнены
    COMPENSATING   // что-то упало, откатываем предыдущие шаги
}
