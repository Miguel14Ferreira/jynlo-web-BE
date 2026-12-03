package com.example.desporto24.repository.payment;

import com.example.desporto24.model.payment.TournamentOnlinePayment;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TournamentOnlinePaymentRepository extends JpaRepository<TournamentOnlinePayment, String> {
    java.util.List<TournamentOnlinePayment> findByTournamentIdAndStatus(Long tournamentId, TournamentOnlinePayment.Status status);
    java.util.List<TournamentOnlinePayment> findByTournamentIdAndProfileIdAndStatus(Long tournamentId, Long profileId, TournamentOnlinePayment.Status status);
    java.util.List<TournamentOnlinePayment> findByTournamentIdAndTeamIdAndStatus(Long tournamentId, Long teamId, TournamentOnlinePayment.Status status);
    java.util.Optional<TournamentOnlinePayment> findFirstByPaymentIntentId(String paymentIntentId);
}
