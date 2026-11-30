package com.tbank.trips.domain;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = """
        Общий статус заказа:
        * IN_PROGRESS — процесс идёт
        * COMPLETED — всё подтверждено
        * COMPENSATING — что-то упало, откатываем предыдущие шаги
        * FAILED — отказ, все компенсации выполнены
        * COMPENSATION_FAILED - автоматические откаты исчерпаны, нужен человек
        """)
public enum TripStatus {
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    COMPENSATING,
    COMPENSATION_FAILED
}