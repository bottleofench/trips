package com.tbank.trips.repository;

import com.tbank.trips.domain.TripOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface TripOrderRepository extends JpaRepository<TripOrder, String> {
    Optional<TripOrder> findByIdempotencyKey(String idempotencyKey);
}