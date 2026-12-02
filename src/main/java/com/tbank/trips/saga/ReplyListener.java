package com.tbank.trips.saga;

import com.tbank.trips.messaging.StepCommand;
import com.tbank.trips.messaging.StepReply;
import com.tbank.trips.messaging.Topics;
import com.tbank.trips.v2.BookingService;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@Orchestrator
@RequiredArgsConstructor
public class ReplyListener {
    private final SagaCoordinator saga;
    private final BookingService booking;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = Topics.REPLIES, groupId = "trips-orchestrator")
    public void on(String payload) {
        StepReply reply = objectMapper.readValue(payload, StepReply.class);
        if (StepCommand.isV2BookingKey(reply.bookingKey())) {
            booking.onReply(reply);
        } else {
            saga.onReply(reply);
        }
    }
}
