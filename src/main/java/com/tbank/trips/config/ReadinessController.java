package com.tbank.trips.config;

import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Hidden
@RestController
@RequiredArgsConstructor
class ReadinessController {
    private final KafkaListenerEndpointRegistry listeners;

    @GetMapping("/internal/ready")
    ResponseEntity<Void> ready() {
        var containers = listeners.getListenerContainers();
        boolean ready = !containers.isEmpty() && containers.stream().allMatch(ReadinessController::hasAssignment);
        return ResponseEntity.status(ready ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).build();
    }

    private static boolean hasAssignment(MessageListenerContainer container) {
        var partitions = container.getAssignedPartitions();
        return partitions != null && !partitions.isEmpty();
    }
}
