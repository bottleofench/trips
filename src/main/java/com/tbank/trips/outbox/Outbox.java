package com.tbank.trips.outbox;

import com.tbank.trips.repository.OutboxRepository;
import com.tbank.trips.saga.Orchestrator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service @Orchestrator
@RequiredArgsConstructor
public class Outbox {
    private final OutboxRepository repo;
    private final ObjectMapper objectMapper;

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String topic, String key, Object payload) {
        repo.save(new OutboxMessage(topic, key, objectMapper.writeValueAsString(payload)));
    }
}