package com.example.desporto24.repository.payment;

import com.example.desporto24.model.payment.VenueOnlinePayment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VenueOnlinePaymentRepository extends JpaRepository<VenueOnlinePayment, String> {
    java.util.List<VenueOnlinePayment> findByBookingIdAndStatus(Long bookingId, VenueOnlinePayment.Status status);
    java.util.Optional<VenueOnlinePayment> findFirstByPaymentIntentId(String paymentIntentId);
}
