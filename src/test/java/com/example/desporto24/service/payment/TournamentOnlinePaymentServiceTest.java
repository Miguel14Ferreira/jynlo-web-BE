package com.example.desporto24.service.payment;

import com.example.desporto24.model.community.TournamentEntryPayment;
import com.example.desporto24.model.payment.TournamentOnlinePayment;
import com.example.desporto24.repository.community.TournamentEntryPaymentRepository;
import com.example.desporto24.repository.payment.StripeConnectedAccountRepository;
import com.example.desporto24.repository.payment.TournamentOnlinePaymentRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TournamentOnlinePaymentServiceTest {
    private final StripeClient stripe = mock(StripeClient.class);
    private final TournamentOnlinePaymentRepository payments = mock(TournamentOnlinePaymentRepository.class);
    private final TournamentEntryPaymentRepository entries = mock(TournamentEntryPaymentRepository.class);
    private final TournamentOnlinePaymentService service = new TournamentOnlinePaymentService(stripe,
            mock(StripeConnectedAccountRepository.class), payments, entries, "https://jynlosports.com");

    private TournamentOnlinePayment pending() {
        TournamentOnlinePayment row = new TournamentOnlinePayment();
        row.setCheckoutSessionId("cs_t");
        row.setTournamentId(5L);
        row.setProfileId(8L);
        row.setStripeAccountId("acct_org");
        row.setStatus(TournamentOnlinePayment.Status.PENDING);
        return row;
    }

    @Test
    void aPaidCheckoutConfirmsTheEntryWithoutTheOrganiser() {
        when(payments.findById("cs_t")).thenReturn(Optional.of(pending()));
        when(entries.findByTournamentIdAndProfileId(5L, 8L)).thenReturn(Optional.empty());
        assertTrue(service.markPaid("cs_t", "acct_org", "pi_1"));
        verify(entries).save(argThat((TournamentEntryPayment e) ->
                e.getTournamentId() == 5L && e.getProfileId() == 8L && e.getConfirmedAt() != null));
    }

    @Test
    void unknownCheckoutsAreLeftToGamesAndOtherAccountsAreIgnored() {
        when(payments.findById("cs_x")).thenReturn(Optional.empty());
        assertFalse(service.markPaid("cs_x", "acct_org", "pi"));
        when(payments.findById("cs_t")).thenReturn(Optional.of(pending()));
        assertTrue(service.markPaid("cs_t", "acct_other", "pi"));
        verify(entries, never()).save(any());
    }

    @Test
    void aTeamCheckoutMarksTheTeamPaidAndNotThePlayer() {
        var teams = mock(com.example.desporto24.repository.community.CommunityTournamentTeamRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "teams", teams);
        TournamentOnlinePayment row = pending();
        row.setTeamId(3L);
        when(payments.findById("cs_t")).thenReturn(Optional.of(row));
        var team = new com.example.desporto24.model.community.CommunityTournamentTeam();
        team.setId(3L);
        when(teams.findById(3L)).thenReturn(Optional.of(team));
        assertTrue(service.markPaid("cs_t", "acct_org", "pi_2"));
        assertNotNull(team.getEntryPaidAt());
        verify(entries, never()).save(any());
    }
}
