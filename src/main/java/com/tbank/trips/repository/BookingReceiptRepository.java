package com.tbank.trips.repository;

import com.tbank.trips.domain.booking.BookingReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BookingReceiptRepository extends JpaRepository<BookingReceipt, String> {}
