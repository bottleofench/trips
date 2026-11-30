package com.tbank.trips.domain;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = """
        Статус отдельного шага:
        * PENDING — ещё не выполнялся
        * SUCCESS — успешно выполнен
        * FAILED — завершился ошибкой
        * CANCELLED — отменён (компенсация)
        """)
public enum StepStatus {
    PENDING, SUCCESS, FAILED, CANCELLED
}