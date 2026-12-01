package com.tbank.trips.saga;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("saga")
public record SagaProperties(@DefaultValue("10s") Duration stepTimeout,
                             @DefaultValue("30s") Duration compensationRetryAfter,
                             @DefaultValue("5") int maxCompensationAttempts) {}