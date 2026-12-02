package com.tbank.trips.provider.kafka;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

interface ProviderReservationRepository extends JpaRepository<ProviderReservation, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select reservation from ProviderReservation reservation where reservation.bookingKey = :key")
    Optional<ProviderReservation> lockByKey(@Param("key") String key);
}
