package com.example.desporto24.repository.payment;

import com.example.desporto24.model.payment.SessionOnlinePayment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionOnlinePaymentRepository extends JpaRepository<SessionOnlinePayment, String> {
    java.util.List<SessionOnlinePayment> findBySessionIdAndStatus(Long sessionId, SessionOnlinePayment.Status status);
    java.util.List<SessionOnlinePayment> findByParticipantIdAndStatus(Long participantId, SessionOnlinePayment.Status status);
    java.util.Optional<SessionOnlinePayment> findFirstByPaymentIntentId(String paymentIntentId);
    java.util.List<SessionOnlinePayment> findByGuestRequestIdAndStatus(Long guestRequestId, SessionOnlinePayment.Status status);
}
