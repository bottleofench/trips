package com.tbank.trips.messaging;

import com.tbank.trips.domain.StepType;
import com.tbank.trips.dto.CreateTripRequest;

public record StepCommand(String orderId, StepType step, CommandAction action,
                          String bookingKey, String bookingId, CreateTripRequest trip) {}