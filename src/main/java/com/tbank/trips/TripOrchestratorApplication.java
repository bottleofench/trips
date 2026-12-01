package com.tbank.trips;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TripOrchestratorApplication {

    public static void main(String[] args) {
        SpringApplication.run(TripOrchestratorApplication.class, args);
    }
}