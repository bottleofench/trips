package com.tbank.trips.messaging;

import com.tbank.trips.domain.StepType;

public final class Topics {
    public static final String FLIGHT = "trip.cmd.flight";
    public static final String HOTEL = "trip.cmd.hotel";
    public static final String INSURANCE = "trip.cmd.insurance";
    public static final String TRANSFER = "trip.cmd.transfer";
    public static final String REPLIES = "trip.replies";
    public static final String DLT = "trip.dlt";

    private Topics() {}

    public static String commandTopic(StepType t) {
        return switch (t) {
            case FLIGHT -> FLIGHT;
            case HOTEL -> HOTEL;
            case INSURANCE -> INSURANCE;
            case TRANSFER -> TRANSFER;
        };
    }
}
