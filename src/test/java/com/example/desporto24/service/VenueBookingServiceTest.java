package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.venue.*;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionCourtBookingRepository;
import com.example.desporto24.repository.venue.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VenueBookingServiceTest {
    private final VenueRepository venues = mock(VenueRepository.class);
    private final VenueOwnershipClaimRepository claims = mock(VenueOwnershipClaimRepository.class);
    private final VenueManagerRepository managers = mock(VenueManagerRepository.class);
    private final VenueCourtRepository courts = mock(VenueCourtRepository.class);
    private final VenueOpeningHoursRepository hours = mock(VenueOpeningHoursRepository.class);
    private final VenueBookingRequestRepository bookings = mock(VenueBookingRequestRepository.class);
    private final VenuePaymentSetupRepository paymentSetups = mock(VenuePaymentSetupRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionCourtBookingRepository sessionCourts = mock(SessionCourtBookingRepository.class);
    private final NotificationsRepository notifications = mock(NotificationsRepository.class);
    private final NotificationPreferencesService preferences = mock(NotificationPreferencesService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final VenuePlayerBlockRepository blocks = mock(VenuePlayerBlockRepository.class);
    private final com.example.desporto24.service.payment.VenueOnlinePaymentService venueOnline =
            mock(com.example.desporto24.service.payment.VenueOnlinePaymentService.class);
    private final VenueBookingService service = new VenueBookingService(venues, claims, managers, courts, hours,
            bookings, paymentSetups, profiles, sessions, sessionCourts, notifications, preferences, events, blocks, venueOnline);

    private VenueCourt court;
    private LocalDate tomorrow;

    @BeforeEach
    void setUp() {
        Venue venue = new Venue();
        venue.setId(5L);
        venue.setName("Clube Padel Lisboa");
        venue.setCity("Lisboa");
        when(venues.findById(5L)).thenReturn(Optional.of(venue));
        VenueManager ana = new VenueManager();
        ana.setVenueId(5L);
        ana.setUsername("ana");
        when(managers.findByVenueId(5L)).thenReturn(List.of(ana));
        when(managers.existsByVenueIdAndUsernameIgnoreCase(5L, "ana")).thenReturn(true);
        court = new VenueCourt();
        court.setId(9L);
        court.setVenueId(5L);
        court.setName("Campo 1");
        court.setSlotMinutes(60);
        court.setPriceCents(2400);
        court.setActive(true);
        when(courts.findByVenueIdAndActiveTrueOrderByIdAsc(5L)).thenReturn(List.of(court));
        when(courts.lockById(9L)).thenReturn(Optional.of(court));
        when(courts.findById(9L)).thenReturn(Optional.of(court));
        tomorrow = LocalDate.now(VenueBookingService.ZONE).plusDays(1);
        VenueOpeningHours h = new VenueOpeningHours();
        h.setVenueId(5L);
        h.setDayOfWeek((short) tomorrow.getDayOfWeek().getValue());
        h.setOpenTime("09:00");
        h.setCloseTime("11:00");
        when(hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(5L)).thenReturn(List.of(h));
        when(preferences.allowsInApp(anyString(), any(Notifications.class))).thenReturn(true);
        when(notifications.save(any(Notifications.class))).thenAnswer(i -> i.getArgument(0));
        when(bookings.save(any(VenueBookingRequest.class))).thenAnswer(i -> {
            VenueBookingRequest b = i.getArgument(0);
            if (b.getId() == null) b.setId(77L);
            return b;
        });
    }

    private Instant at(LocalDate day, int hour) {
        return day.atTime(hour, 0).atZone(VenueBookingService.ZONE).toInstant();
    }

    @Test
    void aClaimNeedsAnExplanationAndStaysPendingUntilAnAdminDecides() {
        when(claims.save(any(VenueOwnershipClaim.class))).thenAnswer(i -> i.getArgument(0));
        assertThrows(ResponseStatusException.class, () -> service.claim(5L, "rui", "dono", null));
        VenueBookingService.ClaimView view = service.claim(5L, "rui", "Sou o gerente do clube desde 2020", "912 345 678");
        assertEquals("PENDING", view.status());
        verify(managers, never()).save(any());
    }

    @Test
    void approvingAClaimMakesThePersonAManagerAndTellsThem() {
        VenueOwnershipClaim claim = new VenueOwnershipClaim();
        claim.setId(3L);
        claim.setVenueId(5L);
        claim.setUsername("rui");
        claim.setRoleDescription("Sou o gerente do clube");
        claim.setStatus(VenueOwnershipClaim.Status.PENDING);
        claim.setCreatedAt(Instant.now());
        when(claims.findById(3L)).thenReturn(Optional.of(claim));
        VenueBookingService.ClaimView view = service.decideClaim(3L, "admin", true, null);
        assertEquals("APPROVED", view.status());
        verify(managers).save(argThat(m -> "rui".equals(m.getUsername()) && m.getVenueId() == 5L));
        verify(notifications).save(argThat(n -> "rui".equals(n.getUsername())));
    }

    @Test
    void aRequestForAVenueWithManagersGoesToTheTeamNotToJynlo() {
        when(claims.save(any(VenueOwnershipClaim.class))).thenAnswer(i -> i.getArgument(0));
        service.claim(5L, "rui", "Trabalho na receção do clube", null);
        verify(notifications).save(argThat(n -> "ana".equals(n.getUsername())));
        VenueOwnershipClaim pending = new VenueOwnershipClaim();
        pending.setId(4L);
        pending.setVenueId(5L);
        pending.setUsername("rui");
        pending.setStatus(VenueOwnershipClaim.Status.PENDING);
        when(claims.findByStatusOrderByCreatedAtAsc(VenueOwnershipClaim.Status.PENDING)).thenReturn(List.of(pending));
        assertTrue(service.pendingClaims().isEmpty(), "Jynlo's admin queue only has venues without managers");
        assertEquals(1, service.team(5L, "ana").pendingClaims().size());
    }

    @Test
    void aManagerApprovesTheTeamButOutsidersCannot() {
        VenueOwnershipClaim pending = new VenueOwnershipClaim();
        pending.setId(4L);
        pending.setVenueId(5L);
        pending.setUsername("rui");
        pending.setRoleDescription("Trabalho na receção do clube");
        pending.setStatus(VenueOwnershipClaim.Status.PENDING);
        pending.setCreatedAt(Instant.now());
        when(claims.findById(4L)).thenReturn(Optional.of(pending));
        assertThrows(ResponseStatusException.class, () -> service.decideTeamClaim(5L, 4L, "intruso", true, null));
        service.decideTeamClaim(5L, 4L, "ana", true, null);
        verify(managers).save(argThat(m -> "rui".equals(m.getUsername()) && m.getVenueId() == 5L));
        assertEquals("ana", pending.getDecidedBy());
    }

    @Test
    void aManagerAddsAnExistingAccountAndCannotRemoveTheLastOne() {
        Profile rui = new Profile();
        rui.setUsername("Rui");
        rui.setEnabled(true);
        when(profiles.findUserByUsernameIgnoreCase("rui")).thenReturn(Optional.of(rui));
        service.addTeamMember(5L, "ana", "@rui");
        verify(managers).save(argThat(m -> "Rui".equals(m.getUsername())));
        verify(notifications).save(argThat(n -> "Rui".equals(n.getUsername())));
        assertThrows(ResponseStatusException.class, () -> service.addTeamMember(5L, "ana", "ninguem"));
        assertThrows(ResponseStatusException.class, () -> service.removeTeamMember(5L, "ana", "ana"));
        verify(managers, never()).delete(any());
    }

    @Test
    void slotsFollowTheOpeningHoursAndShowTakenOnes() {
        VenueBookingRequest held = new VenueBookingRequest();
        held.setId(1L);
        held.setCourtId(9L);
        held.setStartAt(at(tomorrow, 9));
        held.setEndAt(at(tomorrow, 10));
        held.setStatus(VenueBookingRequest.Status.CONFIRMED);
        when(bookings.holdingInVenue(eq(5L), any(), any(), any())).thenReturn(List.of(held));
        VenueBookingService.DaySlots day = service.slots(5L, tomorrow.toString());
        List<VenueBookingService.Slot> slots = day.courts().get(0).slots();
        assertEquals(2, slots.size());
        assertFalse(slots.get(0).free());
        assertTrue(slots.get(1).free());
        assertEquals(at(tomorrow, 10), slots.get(1).start());
    }

    @Test
    void aVenueWithoutOpeningHoursDoesNotAcceptBookings() {
        when(hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(5L)).thenReturn(List.of());
        assertFalse(service.offer(5L).acceptsBookings());
        assertThrows(ResponseStatusException.class,
                () -> service.request(5L, "rui", 9L, at(tomorrow, 9).toString(), null, null));
    }

    @Test
    void theOfferSaysWhetherSomeoneAlreadyRunsTheVenue() {
        when(hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(5L)).thenReturn(List.of());
        when(managers.findByVenueId(5L)).thenReturn(List.of());
        assertFalse(service.offer(5L).managed());
        when(managers.findByVenueId(5L)).thenReturn(List.of(new VenueManager()));
        assertTrue(service.offer(5L).managed());
    }

    @Test
    void requestsMustMatchAFreeSlotAndNotifyTheManager() {
        when(bookings.overlapping(eq(9L), any(), any(), any())).thenReturn(List.of());
        assertThrows(ResponseStatusException.class,
                () -> service.request(5L, "rui", 9L, at(tomorrow, 9).plusSeconds(1800).toString(), null, null));
        VenueBookingService.BookingView view = service.request(5L, "rui", 9L, at(tomorrow, 9).toString(), null, "Somos 4");
        assertEquals("PENDING", view.status());
        assertEquals(2400, view.priceCents());
        verify(notifications).save(argThat(n -> "ana".equals(n.getUsername())));
    }

    @Test
    void aManagerCanStopAPlayerBookingAgainAndTheirPendingRequestsAreDeclined() {
        VenueBookingRequest unpaid = new VenueBookingRequest();
        unpaid.setId(80L);
        unpaid.setVenueId(5L);
        unpaid.setCourtId(9L);
        unpaid.setRequesterUsername("rui");
        unpaid.setStatus(VenueBookingRequest.Status.CONFIRMED);
        VenueBookingRequest pending = new VenueBookingRequest();
        pending.setId(81L);
        pending.setVenueId(5L);
        pending.setRequesterUsername("rui");
        pending.setStatus(VenueBookingRequest.Status.PENDING);
        when(bookings.findById(80L)).thenReturn(Optional.of(unpaid));
        when(bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(eq(5L), any())).thenReturn(List.of(pending));
        when(blocks.findFirstByVenueIdAndUsernameIgnoreCase(5L, "rui")).thenReturn(Optional.empty());
        when(blocks.save(any())).thenAnswer(i -> i.getArgument(0));

        assertThrows(ResponseStatusException.class, () -> service.blockRequester(80L, "rui", "NOT_PAID"));
        assertThrows(ResponseStatusException.class, () -> service.blockRequester(80L, "ana", "nada"));
        assertEquals("NOT_PAID", service.blockRequester(80L, "ana", "not_paid").reason());
        assertEquals(VenueBookingRequest.Status.DECLINED, pending.getStatus());

        when(blocks.existsByVenueIdAndUsernameIgnoreCase(5L, "rui")).thenReturn(true);
        assertThrows(ResponseStatusException.class,
                () -> service.request(5L, "rui", 9L, at(tomorrow, 9).toString(), null, null));
    }

    @Test
    void aTakenSlotCannotBeRequestedTwice() {
        when(bookings.overlapping(eq(9L), any(), any(), any())).thenReturn(List.of(new VenueBookingRequest()));
        assertThrows(ResponseStatusException.class,
                () -> service.request(5L, "rui", 9L, at(tomorrow, 9).toString(), null, null));
    }

    @Test
    void onlyAManagerAnswersAndConfirmingMarksTheGameCourtAsBooked() {
        VenueBookingRequest b = new VenueBookingRequest();
        b.setId(77L);
        b.setVenueId(5L);
        b.setCourtId(9L);
        b.setRequesterUsername("rui");
        b.setStartAt(at(tomorrow, 9));
        b.setEndAt(at(tomorrow, 10));
        b.setStatus(VenueBookingRequest.Status.PENDING);
        b.setSessionId(12L);
        b.setCreatedAt(Instant.now());
        when(bookings.findById(77L)).thenReturn(Optional.of(b));
        when(bookings.overlapping(eq(9L), any(), any(), any())).thenReturn(List.of(b));
        assertThrows(ResponseStatusException.class, () -> service.decide(77L, "rui", true, null));
        VenueBookingService.BookingView view = service.decide(77L, "ana", true, "Até amanhã");
        assertEquals("CONFIRMED", view.status());
        verify(sessionCourts).save(argThat(row -> row.getSessionId() == 12L && row.isBooked()));
        verify(notifications).save(argThat(n -> "rui".equals(n.getUsername())));
    }

    @Test
    void openingHoursRejectOverlapsAndBadTimes() {
        assertThrows(ResponseStatusException.class, () -> service.saveHours(5L, "ana",
                List.of(new VenueBookingService.HoursInput(1, "09:00", "12:00"),
                        new VenueBookingService.HoursInput(1, "11:00", "13:00"))));
        assertThrows(ResponseStatusException.class, () -> service.saveHours(5L, "ana",
                List.of(new VenueBookingService.HoursInput(1, "9h", "12:00"))));
        assertThrows(ResponseStatusException.class, () -> service.saveHours(5L, "rui",
                List.of(new VenueBookingService.HoursInput(1, "09:00", "12:00"))));
    }

    @Test
    void automaticPaymentsNeedTheVenuesOwnStripeAccount() {
        assertThrows(ResponseStatusException.class, () -> service.savePayment(5L, "ana", "ONLINE", null));
        when(venueOnline.venueCanReceive(5L)).thenReturn(true);
        service.savePayment(5L, "ana", "ONLINE", null);
        verify(paymentSetups).save(argThat(p -> "ONLINE".equals(p.getMethod()) && p.getMbwayPhone() == null));
    }

    @Test
    void mbwayNeedsAPortugueseMobileAndIsShownOnceTheBookingIsConfirmed() {
        assertThrows(ResponseStatusException.class, () -> service.savePayment(5L, "ana", "MBWAY", "212345678"));
        service.savePayment(5L, "ana", "MBWAY", "+351 912 345 678");
        verify(paymentSetups).save(argThat(p -> "912345678".equals(p.getMbwayPhone()) && "MBWAY".equals(p.getMethod())));

        VenuePaymentSetup setup = new VenuePaymentSetup();
        setup.setVenueId(5L);
        setup.setMethod("MBWAY");
        setup.setMbwayPhone("912345678");
        when(paymentSetups.findById(5L)).thenReturn(Optional.of(setup));
        VenueBookingRequest b = new VenueBookingRequest();
        b.setId(78L);
        b.setVenueId(5L);
        b.setCourtId(9L);
        b.setRequesterUsername("rui");
        b.setStartAt(at(tomorrow, 9));
        b.setEndAt(at(tomorrow, 10));
        b.setStatus(VenueBookingRequest.Status.PENDING);
        b.setPriceCents(2400);
        b.setCreatedAt(Instant.now());
        when(bookings.findById(78L)).thenReturn(Optional.of(b));
        assertThrows(ResponseStatusException.class, () -> service.markPaid(78L, "rui", true));
        assertNull(service.mine("rui").stream().findFirst().map(VenueBookingService.BookingView::mbwayPhone).orElse(null));

        b.setStatus(VenueBookingRequest.Status.CONFIRMED);
        VenueBookingService.BookingView paid = service.markPaid(78L, "rui", true);
        assertEquals("912345678", paid.mbwayPhone());
        assertNotNull(paid.paidClaimedAt());
        assertThrows(ResponseStatusException.class, () -> service.confirmPaid(78L, "rui", true));
        assertNotNull(service.confirmPaid(78L, "ana", true).paidConfirmedAt());
        // The player is told the venue received the payment (once).
        verify(notifications).save(argThat(n -> "rui".equals(n.getUsername()) && "Pagamento confirmado".equals(n.getSubject())));
        service.confirmPaid(78L, "ana", true);
        verify(notifications, times(1)).save(argThat(n -> "Pagamento confirmado".equals(n.getSubject())));
    }

    @Test
    void searchListsOnlyFreeSlotsAndFiltersBySportPlaceAndTime() {
        court.setSport("Padel");
        when(courts.venuesAcceptingBookings()).thenReturn(List.of(5L));
        VenueBookingRequest held = new VenueBookingRequest();
        held.setId(1L);
        held.setCourtId(9L);
        held.setStartAt(at(tomorrow, 9));
        held.setEndAt(at(tomorrow, 10));
        held.setStatus(VenueBookingRequest.Status.CONFIRMED);
        when(bookings.holdingInVenue(eq(5L), any(), any(), any())).thenReturn(List.of(held));
        List<VenueBookingService.VenueAvailability> found = service.search(tomorrow.toString(), "pádel", "lisb", null, null);
        assertEquals(1, found.size());
        assertEquals(List.of(at(tomorrow, 10)), found.get(0).courts().get(0).slots().stream()
                .map(VenueBookingService.Slot::start).toList());
        assertTrue(service.search(tomorrow.toString(), "ténis", null, null, null).isEmpty());
        assertTrue(service.search(tomorrow.toString(), null, "Porto", null, null).isEmpty());
        assertTrue(service.search(tomorrow.toString(), null, null, "11:00", null).isEmpty());
    }

    @Test
    void onlyTheRequesterCanLinkABookingToAGame() {
        VenueBookingRequest b = new VenueBookingRequest();
        b.setId(40L);
        b.setVenueId(5L);
        b.setCourtId(9L);
        b.setRequesterUsername("rui");
        b.setStartAt(at(tomorrow, 9));
        b.setEndAt(at(tomorrow, 10));
        b.setStatus(VenueBookingRequest.Status.PENDING);
        when(bookings.findById(40L)).thenReturn(Optional.of(b));
        assertThrows(ResponseStatusException.class, () -> service.linkSession(40L, "maria", 3L));
        verify(bookings, never()).save(any());
    }

    private void profile(String username, String role) {
        Profile p = new Profile();
        p.setUsername(username);
        p.setRole(role);
        p.setEnabled(true);
        p.setNotLocked(true);
        when(profiles.findUserByUsernameIgnoreCase(username)).thenReturn(Optional.of(p));
    }

    @Test
    void anAdminCanSetUpAVenueOnItsBehalfButNotDecideBookings() {
        profile("equipa", "ROLE_ADMIN");
        when(courts.findByVenueIdOrderByIdAsc(5L)).thenReturn(List.of(court));
        assertDoesNotThrow(() -> service.managerOffer(5L, "equipa"));
        assertDoesNotThrow(() -> service.venueRequests(5L, "equipa"));
        VenueBookingService.ManagementStatus status = service.status(5L, "equipa");
        assertFalse(status.manager());
        assertTrue(status.adminSetup());
        VenueBookingRequest b = new VenueBookingRequest();
        b.setId(77L);
        b.setVenueId(5L);
        b.setStatus(VenueBookingRequest.Status.PENDING);
        when(bookings.findById(77L)).thenReturn(Optional.of(b));
        assertThrows(ResponseStatusException.class, () -> service.decide(77L, "equipa", true, null));
    }

    @Test
    void aPlayerWhoIsNotAManagerCannotSetUpAVenue() {
        profile("rui", "ROLE_USER");
        assertThrows(ResponseStatusException.class, () -> service.managerOffer(5L, "rui"));
        assertFalse(service.status(5L, "rui").adminSetup());
    }

    @Test
    void aVenueSetUpByAnAdminOnlyAcceptsBookingsOnceItHasAManager() {
        when(managers.findByVenueId(5L)).thenReturn(List.of());
        assertFalse(service.accepts(5L));
    }

    @Test
    void aPausedVenueKeepsItsSetupButStopsTakingBookings() {
        var pauses = mock(com.example.desporto24.repository.venue.VenueBookingPauseRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "pauses", pauses);
        when(pauses.existsById(5L)).thenReturn(true);
        assertFalse(service.accepts(5L));
        when(courts.venuesAcceptingBookings()).thenReturn(List.of(5L));
        assertTrue(service.venuesAcceptingBookings().isEmpty());
        when(pauses.existsById(5L)).thenReturn(false);
        assertTrue(service.accepts(5L));
    }

    @Test
    void theLastManagerLeavingDeclinesOpenRequestsAndTellsConfirmedPlayers() {
        VenueBookingRequest open = new VenueBookingRequest();
        open.setId(70L); open.setVenueId(5L); open.setCourtId(9L); open.setRequesterUsername("rui");
        open.setStartAt(at(tomorrow, 10)); open.setStatus(VenueBookingRequest.Status.PENDING);
        VenueBookingRequest held = new VenueBookingRequest();
        held.setId(71L); held.setVenueId(5L); held.setCourtId(9L); held.setRequesterUsername("eva");
        held.setStartAt(at(tomorrow, 11)); held.setStatus(VenueBookingRequest.Status.CONFIRMED);
        when(bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(eq(5L), any())).thenReturn(List.of(open, held));

        service.leave(5L, "ana");

        verify(managers).delete(any(VenueManager.class));
        assertEquals(VenueBookingRequest.Status.DECLINED, open.getStatus());
        assertEquals(VenueBookingRequest.Status.CONFIRMED, held.getStatus(), "a confirmed booking stands with the venue");
        verify(notifications).save(argThat(n -> "rui".equals(n.getUsername()) && "Reserva recusada".equals(n.getSubject())));
        verify(notifications).save(argThat(n -> "eva".equals(n.getUsername()) && "Reserva mantém-se".equals(n.getSubject())));
    }

    private VenueBookingRequest confirmedFor(String who, Instant start) {
        VenueBookingRequest b = new VenueBookingRequest();
        b.setId(80L); b.setVenueId(5L); b.setCourtId(9L); b.setRequesterUsername(who);
        b.setStartAt(start); b.setEndAt(start.plus(Duration.ofHours(1)));
        b.setStatus(VenueBookingRequest.Status.CONFIRMED);
        when(bookings.findById(80L)).thenReturn(java.util.Optional.of(b));
        return b;
    }

    private void rules(int hours, String refund) {
        var policies = mock(com.example.desporto24.repository.venue.VenueCancellationPolicyRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "policies", policies);
        var p = new com.example.desporto24.model.venue.VenueCancellationPolicy();
        p.setVenueId(5L); p.setCancelHours(hours); p.setRefundMode(refund);
        when(policies.findById(5L)).thenReturn(java.util.Optional.of(p));
    }

    @Test
    void thePlayerCannotCancelAfterTheVenuesDeadline() {
        rules(24, "ALWAYS");
        var b = confirmedFor("rui", Instant.now().plus(Duration.ofHours(5)));
        assertThrows(ResponseStatusException.class, () -> service.cancel(80L, "rui"));
        assertEquals(VenueBookingRequest.Status.CONFIRMED, b.getStatus());
    }

    @Test
    void cancellingInTimeRefundsOnlyWhenTheVenueSaysSo() {
        rules(2, "ALWAYS");
        confirmedFor("rui", Instant.now().plus(Duration.ofHours(5)));
        service.cancel(80L, "rui");
        verify(venueOnline).refundBooking(80L);

        rules(2, "NEVER");
        var again = confirmedFor("rui", Instant.now().plus(Duration.ofHours(5)));
        clearInvocations(venueOnline);
        service.cancel(80L, "rui");
        assertEquals(VenueBookingRequest.Status.CANCELLED, again.getStatus());
        verify(venueOnline, never()).refundBooking(any());
    }

    @Test
    void theVenueCancelsWithAReasonAndChoosesWhetherToRefund() {
        var b = confirmedFor("eva", Instant.now().plus(Duration.ofHours(3)));
        assertThrows(ResponseStatusException.class, () -> service.cancelByVenue(80L, "ana", "", false));
        service.cancelByVenue(80L, "ana", "Campo em obras", false);
        assertEquals(VenueBookingRequest.Status.CANCELLED, b.getStatus());
        assertEquals("Campo em obras", b.getOwnerNote());
        verify(venueOnline, never()).refundBooking(any());
        verify(notifications).save(argThat(n -> "eva".equals(n.getUsername())
                && "Reserva cancelada pelo recinto".equals(n.getSubject())));
    }

    @Test
    void aCourtLeftOutIsRemovedUnlessItStillHasBookings() {
        VenueCourt one = new VenueCourt(); one.setId(9L); one.setVenueId(5L); one.setName("Campo 1"); one.setActive(true);
        VenueCourt two = new VenueCourt(); two.setId(10L); two.setVenueId(5L); two.setName("Campo 2"); two.setActive(true);
        when(courts.findByVenueIdOrderByIdAsc(5L)).thenReturn(List.of(one, two));
        when(courts.save(any())).thenAnswer(i -> i.getArgument(0));
        var keepOne = List.of(new VenueBookingService.CourtInput(9L, "Campo 1", "Padel", 2000, 60, true));

        VenueBookingRequest held = new VenueBookingRequest();
        held.setCourtId(10L); held.setStatus(VenueBookingRequest.Status.CONFIRMED);
        when(bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(eq(5L), any())).thenReturn(List.of(held));
        assertThrows(ResponseStatusException.class, () -> service.saveCourts(5L, "ana", keepOne));
        assertNull(two.getRemovedAt());

        when(bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(eq(5L), any())).thenReturn(List.of());
        service.saveCourts(5L, "ana", keepOne);
        assertNotNull(two.getRemovedAt());
        assertFalse(two.isActive());
    }

    @Test
    void withAutomaticPaymentThePlayerPaysWhenAskingAndThePaymentConfirms() {
        when(bookings.overlapping(eq(9L), any(), any(), any())).thenReturn(List.of());
        VenuePaymentSetup online = new VenuePaymentSetup();
        online.setVenueId(5L); online.setMethod("ONLINE");
        when(paymentSetups.findById(5L)).thenReturn(Optional.of(online));
        when(venueOnline.venueCanReceive(5L)).thenReturn(true);

        var view = service.request(5L, "rui", 9L, at(tomorrow, 9).toString(), null, null);
        assertEquals("PENDING", view.status());
        assertNotNull(view.payBy(), "the slot is held while the player pays");
        verify(notifications, never()).save(argThat(n -> "ana".equals(n.getUsername())));

        VenueBookingRequest waiting = new VenueBookingRequest();
        waiting.setId(90L); waiting.setVenueId(5L); waiting.setCourtId(9L); waiting.setRequesterUsername("rui");
        waiting.setStartAt(at(tomorrow, 9)); waiting.setEndAt(at(tomorrow, 10));
        waiting.setStatus(VenueBookingRequest.Status.PENDING); waiting.setPayBy(Instant.now().plusSeconds(600));
        when(bookings.findById(90L)).thenReturn(Optional.of(waiting));
        assertThrows(ResponseStatusException.class, () -> service.decide(90L, "ana", true, null),
                "the venue does not answer a request that is being paid");

        service.onBookingPaid(new com.example.desporto24.service.payment.VenueOnlinePaymentService.BookingPaid(90L));
        assertEquals(VenueBookingRequest.Status.CONFIRMED, waiting.getStatus());
        assertNull(waiting.getPayBy());
        verify(notifications).save(argThat(n -> "ana".equals(n.getUsername()) && "Nova reserva paga".equals(n.getSubject())));
    }

    @Test
    void anUnpaidRequestGivesItsSlotBack() {
        VenueBookingRequest late = new VenueBookingRequest();
        late.setId(91L); late.setVenueId(5L); late.setCourtId(9L); late.setRequesterUsername("rui");
        late.setStartAt(at(tomorrow, 9)); late.setStatus(VenueBookingRequest.Status.PENDING);
        late.setPayBy(Instant.now().minusSeconds(60));
        when(bookings.findTop100ByStatusAndPayByBefore(eq(VenueBookingRequest.Status.PENDING), any())).thenReturn(List.of(late));
        service.releaseUnpaid();
        assertEquals(VenueBookingRequest.Status.CANCELLED, late.getStatus());
    }
}
