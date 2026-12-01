package com.tbank.trips.repository;

import com.tbank.trips.outbox.OutboxMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface OutboxRepository extends JpaRepository<OutboxMessage, Long> {
    List<OutboxMessage> findTop100ByOrderByIdAsc();
}