package com.tbank.trips.saga;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@Orchestrator @EnableScheduling
public class SagaConfig {}