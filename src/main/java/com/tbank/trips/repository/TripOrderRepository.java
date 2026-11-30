package com.tbank.trips.repository;

import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TripOrderRepository extends JpaRepository<TripOrder, String> {
    Optional<TripOrder> findByIdempotencyKey(String idempotencyKey);
    List<TripOrder> findByStatusIn(Collection<TripStatus> statuses);
}