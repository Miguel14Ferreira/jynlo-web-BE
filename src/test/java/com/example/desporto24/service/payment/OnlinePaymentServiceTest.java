package com.example.desporto24.service.payment;

import com.example.desporto24.model.payment.SessionOnlinePayment;
import com.example.desporto24.model.session.SessionParticipantPayment;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.payment.SessionOnlinePaymentRepository;
import com.example.desporto24.repository.payment.StripeConnectedAccountRepository;
import com.example.desporto24.repository.session.SessionParticipantPaymentRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionPaymentSetupRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OnlinePaymentServiceTest {
    private final StripeClient stripe = mock(StripeClient.class);
    private final StripeConnectedAccountRepository accounts = mock(StripeConnectedAccountRepository.class);
    private final SessionOnlinePaymentRepository online = mock(SessionOnlinePaymentRepository.class);
    private final SessionParticipantPaymentRepository participantPayments = mock(SessionParticipantPaymentRepository.class);
    private final OnlinePaymentService service = new OnlinePaymentService(stripe, accounts, online,
            mock(SessionRepository.class), mock(SessionParticipantRepository.class), participantPayments,
            mock(SessionPaymentSetupRepository.class), mock(ProfileRepository.class),
            mock(VenueOnlinePaymentService.class), "https://jynlosports.com/");

    private SessionOnlinePayment pending() {
        SessionOnlinePayment row = new SessionOnlinePayment();
        row.setCheckoutSessionId("cs_1");
        row.setParticipantId(42L);
        row.setStripeAccountId("acct_org");
        row.setStatus(SessionOnlinePayment.Status.PENDING);
        return row;
    }

    @Test
    void aPaidCheckoutMarksThePlaceClaimedAndConfirmed() {
        when(online.findById("cs_1")).thenReturn(Optional.of(pending()));
        when(participantPayments.findById(42L)).thenReturn(Optional.empty());
        service.markPaid("cs_1", "acct_org");
        ArgumentCaptor<SessionParticipantPayment> saved = ArgumentCaptor.forClass(SessionParticipantPayment.class);
        verify(participantPayments).save(saved.capture());
        assertNotNull(saved.getValue().getClaimedAt());
        assertNotNull(saved.getValue().getConfirmedAt());
    }

    @Test
    void ignoresEventsFromAnotherAccountOrAlreadyPaid() {
        when(online.findById("cs_1")).thenReturn(Optional.of(pending()));
        service.markPaid("cs_1", "acct_someone_else");
        SessionOnlinePayment paid = pending();
        paid.setStatus(SessionOnlinePayment.Status.PAID);
        when(online.findById("cs_2")).thenReturn(Optional.of(paid));
        service.markPaid("cs_2", "acct_org");
        service.markPaid("cs_unknown", "acct_org");
        verify(participantPayments, never()).save(any());
    }

    @Test
    void statusIsUnavailableWithoutStripeKeys() {
        when(stripe.enabled()).thenReturn(false);
        assertFalse(service.status("ana").available());
        assertFalse(service.organiserCanReceive("ana"));
    }

    @Test
    void returnPathsStayOnTheSite() {
        assertEquals("/menu/events/5", OnlinePaymentService.safePath("/menu/events/5"));
        assertEquals("/menu/feed", OnlinePaymentService.safePath("https://evil.example"));
        assertEquals("/menu/feed", OnlinePaymentService.safePath("//evil.example"));
        assertEquals("/menu/feed", OnlinePaymentService.safePath(null));
    }

    @Test
    void pricesBecomeCents() {
        assertEquals(350, OnlinePaymentService.cents(new BigDecimal("3.5")));
        assertEquals(0, OnlinePaymentService.cents(null));
    }

    private SessionOnlinePayment paid(String checkout, Long participant, String intent) {
        SessionOnlinePayment row = pending();
        row.setCheckoutSessionId(checkout);
        row.setSessionId(5L);
        row.setParticipantId(participant);
        row.setStatus(SessionOnlinePayment.Status.PAID);
        row.setPaymentIntentId(intent);
        return row;
    }

    @Test
    void theCheckoutKeepsThePaymentIntentSoItCanBeRefunded() {
        SessionOnlinePayment row = pending();
        when(online.findById("cs_1")).thenReturn(Optional.of(row));
        service.markPaid("cs_1", "acct_org", "pi_1");
        assertEquals("pi_1", row.getPaymentIntentId());
    }

    @Test
    void cancellingAGameRefundsEveryInAppPaymentOnTheOrganisersAccount() {
        when(stripe.enabled()).thenReturn(true);
        SessionOnlinePayment a = paid("cs_a", 1L, "pi_a"), b = paid("cs_b", 2L, "pi_b");
        when(online.findBySessionIdAndStatus(5L, SessionOnlinePayment.Status.PAID)).thenReturn(java.util.List.of(a, b));

        assertEquals(2, service.refundCancelledSession(5L));

        verify(stripe).refund("acct_org", "pi_a", "jynlo-refund-cs_a");
        verify(stripe).refund("acct_org", "pi_b", "jynlo-refund-cs_b");
        assertEquals(SessionOnlinePayment.Status.REFUNDED, a.getStatus());
        assertNotNull(b.getRefundedAt());
    }

    @Test
    void oneFailedRefundDoesNotStopTheOthers() {
        when(stripe.enabled()).thenReturn(true);
        SessionOnlinePayment a = paid("cs_a", 1L, "pi_a"), b = paid("cs_b", 2L, "pi_b");
        when(online.findBySessionIdAndStatus(5L, SessionOnlinePayment.Status.PAID)).thenReturn(java.util.List.of(a, b));
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY))
                .when(stripe).refund("acct_org", "pi_a", "jynlo-refund-cs_a");

        assertEquals(1, service.refundCancelledSession(5L));

        assertEquals(SessionOnlinePayment.Status.PAID, a.getStatus());
        assertEquals(SessionOnlinePayment.Status.REFUNDED, b.getStatus());
    }

    @Test
    void refundedPlayersAreToldAndTheOrganiserHearsAboutFailures() {
        var sessionPayments = mock(com.example.desporto24.service.SessionPaymentService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "sessionPayments", sessionPayments);
        when(stripe.enabled()).thenReturn(true);
        SessionOnlinePayment a = paid("cs_a", 1L, "pi_a"), b = paid("cs_b", 2L, "pi_b");
        when(online.findBySessionIdAndStatus(5L, SessionOnlinePayment.Status.PAID)).thenReturn(java.util.List.of(a, b));
        doThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY))
                .when(stripe).refund("acct_org", "pi_a", "jynlo-refund-cs_a");

        service.refundCancelledSession(5L);

        verify(sessionPayments).notifyRefunded(5L, 2L, b.getAmountCents());
        verify(sessionPayments, never()).notifyRefunded(eq(5L), eq(1L), anyInt());
        verify(sessionPayments).notifyRefundsFailed(5L, 1);
    }

    @Test
    void withoutStripeKeysNothingIsRefunded() {
        when(stripe.enabled()).thenReturn(false);
        assertEquals(0, service.refundCancelledSession(5L));
        verify(stripe, never()).refund(any(), any(), any());
    }

    @Test
    void aRefundMadeInStripeMarksThePlaceUnpaidAgain() {
        SessionOnlinePayment row = paid("cs_a", 42L, "pi_a");
        when(online.findFirstByPaymentIntentId("pi_a")).thenReturn(Optional.of(row));
        SessionParticipantPayment payment = new SessionParticipantPayment();
        payment.setParticipantId(42L);
        payment.setClaimedAt(java.time.Instant.now());
        payment.setConfirmedAt(java.time.Instant.now());
        when(participantPayments.findById(42L)).thenReturn(Optional.of(payment));

        service.markRefunded("pi_a", "acct_org");

        assertEquals(SessionOnlinePayment.Status.REFUNDED, row.getStatus());
        assertNull(payment.getConfirmedAt());
        assertNull(payment.getClaimedAt());
    }

    @Test
    void aGuestWhoPaysInTheAppIsMarkedPaidAndARefundUndoesIt() {
        var guests = mock(com.example.desporto24.repository.session.SessionGuestRequestRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guestRequests", guests);
        var guest = new com.example.desporto24.model.session.SessionGuestRequest();
        when(guests.findById(77L)).thenReturn(Optional.of(guest));
        SessionOnlinePayment row = pending();
        row.setParticipantId(null);
        row.setGuestRequestId(77L);
        when(online.findById("cs_1")).thenReturn(Optional.of(row));

        service.markPaid("cs_1", "acct_org", "pi_g");

        assertNotNull(guest.getPaidConfirmedAt());
        verify(participantPayments, never()).save(any());

        when(online.findFirstByPaymentIntentId("pi_g")).thenReturn(Optional.of(row));
        service.markRefunded("pi_g", "acct_org");
        assertNull(guest.getPaidConfirmedAt());
        assertEquals(SessionOnlinePayment.Status.REFUNDED, row.getStatus());
    }
}
