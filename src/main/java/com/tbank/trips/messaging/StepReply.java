package com.tbank.trips.messaging;

import com.tbank.trips.domain.StepType;

public record StepReply(String orderId, StepType step, CommandAction action,
                        String bookingKey, boolean success, String bookingId, String error) {
}
