package com.tbank.trips.outbox;

import com.tbank.trips.repository.OutboxRepository;
import com.tbank.trips.saga.Orchestrator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@Orchestrator
@RequiredArgsConstructor
public class OutboxRelay {
    private final OutboxRepository repo;
    private final KafkaTemplate<String, String> kafka;

    @Scheduled(fixedDelayString = "${saga.outbox-poll-ms:300}")
    public void relay() {
        for (OutboxMessage m : repo.findTop100ByOrderByIdAsc()) {
            try {
                kafka.send(m.getTopic(), m.getKey(), m.getPayload()).get(5, TimeUnit.SECONDS);
                repo.delete(m);            // at-least-once: дубли гасит идемпотентность получателей
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); return;
            } catch (Exception e) {
                log.warn("Outbox send failed, will retry: {}", e.toString());
                return;                    // сохраняем порядок
            }
        }
    }
}