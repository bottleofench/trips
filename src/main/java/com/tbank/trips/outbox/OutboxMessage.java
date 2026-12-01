package com.tbank.trips.outbox;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "outbox")
@Getter
@NoArgsConstructor
public class OutboxMessage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    private String topic;
    @Column(name = "msg_key") private String key;
    @Column(length = 8000) private String payload;
    private Instant createdAt = Instant.now();

    public OutboxMessage(String topic, String key, String payload) {
        this.topic = topic; this.key = key; this.payload = payload;
    }
}