package com.tbank.trips.repository;

import com.tbank.trips.domain.TripOrder;
import com.tbank.trips.domain.TripStatus;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TripOrderRepository extends JpaRepository<TripOrder, String> {
    Optional<TripOrder> findByIdempotencyKey(String idempotencyKey);
    List<TripOrder> findByStatusIn(Collection<TripStatus> statuses);
    List<TripOrder> findByStatusAndUpdatedAtBefore(TripStatus status, Instant threshold);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update TripOrder o set o.status = :to, o.updatedAt = :now " +
            "where o.id = :id and o.status = :from")
    int transition(@Param("id") String id,
                   @Param("from") TripStatus from,
                   @Param("to") TripStatus to,
                   @Param("now") Instant now);
}