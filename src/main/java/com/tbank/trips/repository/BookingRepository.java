package com.tbank.trips.repository;

import com.tbank.trips.domain.booking.BookingRow;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BookingRepository extends JpaRepository<BookingRow, String> {
    Optional<BookingRow> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select booking from BookingRow booking where booking.id = :id")
    Optional<BookingRow> lockById(@Param("id") String id);

    @Query("select booking.id from BookingRow booking where booking.nextDeadline <= :now order by booking.nextDeadline")
    List<String> findDue(@Param("now") Instant now, Pageable page);
}
