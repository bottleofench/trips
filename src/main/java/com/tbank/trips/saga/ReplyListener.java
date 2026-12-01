package com.tbank.trips.saga;

import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.messaging.Topics;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Component @Orchestrator @RequiredArgsConstructor
public class ReplyListener {
    private final SagaCoordinator saga;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = Topics.REPLIES, groupId = "trips-orchestrator")
    public void on(String payload) {
        saga.onReply(objectMapper.readValue(payload, StepReply.class));
    }
}