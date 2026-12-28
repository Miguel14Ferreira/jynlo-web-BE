package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.model.session.SessionParticipantPayment;
import com.example.desporto24.model.session.SessionPaymentSetup;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionParticipantPaymentRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionPaymentSetupRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SessionPaymentServiceTest {
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
    private final SessionPaymentSetupRepository setups = mock(SessionPaymentSetupRepository.class);
    private final SessionParticipantPaymentRepository payments = mock(SessionParticipantPaymentRepository.class);
    private final SessionPaymentService service = new SessionPaymentService(sessions, profiles, participants, setups, payments);
    private final Map<Long, SessionParticipantPayment> store = new HashMap<>();
    private SessionPaymentSetup setup;

    private Profile profile(long id, String username) {
        Profile p = new Profile();
        p.setId(id);
        p.setUsername(username);
        when(profiles.findUserByUsername(username)).thenReturn(Optional.of(p));
        return p;
    }

    private SessionParticipant participant(long id, Profile profile) {
        SessionParticipant p = new SessionParticipant();
        p.setId(id);
        p.setProfile(profile);
        p.setState(ParticipantState.ACTIVE);
        return p;
    }

    @BeforeEach
    void setUp() {
        Profile ana = profile(1, "ana"), rui = profile(2, "rui"), bea = profile(3, "bea");
        profile(4, "intruso");
        Session session = new Session();
        session.setId(7L);
        session.setProfile(ana);
        session.setPriceAmount(new BigDecimal("4.00"));
        when(sessions.findById(7L)).thenReturn(Optional.of(session));
        List<SessionParticipant> active = List.of(participant(10, ana), participant(20, rui), participant(30, bea));
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE)).thenReturn(active);
        when(participants.findBySessionIdAndProfileIdAndState(eq(7L), anyLong(), eq(ParticipantState.ACTIVE)))
                .thenAnswer(i -> active.stream().filter(p -> p.getProfile().getId().equals(i.getArgument(1))).findFirst());
        when(payments.findById(anyLong())).thenAnswer(i -> Optional.ofNullable(store.get((Long) i.getArgument(0))));
        when(payments.existsById(anyLong())).thenAnswer(i -> store.containsKey((Long) i.getArgument(0)));
        when(payments.save(any())).thenAnswer(i -> { SessionParticipantPayment r = i.getArgument(0); store.put(r.getParticipantId(), r); return r; });
        doAnswer(i -> store.remove((Long) i.getArgument(0))).when(payments).deleteById(anyLong());
        when(payments.findAllById(any())).thenAnswer(i -> {
            List<SessionParticipantPayment> out = new ArrayList<>();
            for (Object id : (Iterable<?>) i.getArgument(0)) if (store.containsKey((Long) id)) out.add(store.get((Long) id));
            return out;
        });
        when(setups.findById(7L)).thenAnswer(i -> Optional.ofNullable(setup));
        when(setups.save(any())).thenAnswer(i -> setup = i.getArgument(0));
    }

    @Test
    void duePaymentsCarryTheMbwayNumberForTheFeedCard() {
        service.setMethod(7L, "ana", "MBWAY", "+351 912 345 678");
        Session session = sessions.findById(7L).orElseThrow();
        session.setSport("Futsal");
        session.setGameDate(new java.util.Date(System.currentTimeMillis() - 2 * 3_600_000L));
        Profile rui = profiles.findUserByUsername("rui").orElseThrow();
        SessionParticipant mine = participant(20, rui);
        mine.setSession(session);
        when(participants.findByProfileAndStateWithGameBetween(org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.eq(ParticipantState.ACTIVE), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(mine));

        var due = service.dueFor("rui", java.time.Instant.now());
        assertEquals(1, due.size());
        assertEquals("MBWAY", due.get(0).method());
        assertEquals("912345678", due.get(0).mbwayPhone());

        // Once he says "Já paguei" it leaves the card.
        service.claim(7L, "rui", true);
        assertTrue(service.dueFor("rui", java.time.Instant.now()).isEmpty());
    }

    @Test
    void beforeTheGameEndsPlayersDoNotSeeTheNumberOrClaimPayment() {
        service.setMethod(7L, "ana", "MBWAY", "+351 912 345 678");
        sessions.findById(7L).orElseThrow().setGameDate(new java.util.Date(System.currentTimeMillis() + 3_600_000L));
        assertNull(service.get(7L, "rui").mbwayPhone(), "the number appears after the game");
        assertNotNull(service.get(7L, "rui").payOpensAt());
        assertEquals("912345678", service.get(7L, "ana").mbwayPhone(), "the organiser always sees it");
        assertThrows(ResponseStatusException.class, () -> service.claim(7L, "rui", true));
    }

    @Test
    void bankTransferShowsTheIbanToPlayersAfterTheGameAndRejectsTypos() {
        var view = service.setMethod(7L, "ana", "TRANSFER", null, "PT50 0002 0123 1234 5678 9015 4", "Ana Silva");
        assertEquals("TRANSFER", view.method());
        assertEquals("PT50000201231234567890154", view.iban());
        assertEquals("Ana Silva", view.ibanHolder());
        assertEquals("PT50000201231234567890154", service.get(7L, "rui").iban());
        assertThrows(ResponseStatusException.class,
                () -> service.setMethod(7L, "ana", "TRANSFER", null, "PT50000201231234567890155", "Ana Silva"));
        sessions.findById(7L).orElseThrow().setGameDate(new java.util.Date(System.currentTimeMillis() + 3_600_000L));
        assertNull(service.get(7L, "rui").iban(), "the IBAN appears after the game, like the MB WAY number");
    }

    @Test
    void organiserSetsMbwayAndOnlyPlayersSeeIt() {
        var view = service.setMethod(7L, "ana", "MBWAY", "+351 912 345 678");
        assertEquals("912345678", view.mbwayPhone());
        assertEquals("MBWAY", view.method());
        assertEquals(2, view.playerCount(), "organiser is not counted as a payer");
        assertEquals("912345678", service.get(7L, "rui").mbwayPhone());
        assertTrue(service.get(7L, "rui").players().isEmpty(), "players do not see each other's status");
        assertThrows(ResponseStatusException.class, () -> service.get(7L, "intruso"));
        assertThrows(ResponseStatusException.class, () -> service.setMethod(7L, "rui", "MBWAY", "912345678"));

        var inPerson = service.setMethod(7L, "ana", "IN_PERSON", "912345678");
        assertEquals("IN_PERSON", inPerson.method());
        assertNull(inPerson.mbwayPhone(), "no number is kept for payment on the day");
        assertThrows(ResponseStatusException.class, () -> service.setMethod(7L, "ana", "BITCOIN", null));
        assertThrows(ResponseStatusException.class, () -> service.setMethod(7L, "ana", "MBWAY", null));
    }

    @Test
    void organiserIsToldOnceWhenEveryoneHasPaid() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        service.confirm(7L, "ana", "rui", true);
        verify(notifications, never()).save(any());
        service.confirm(7L, "ana", "bea", true);
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("ana", captor.getValue().getUsername());
        assertEquals(com.example.desporto24.enumeration.NotificationType.PAYMENTS_COMPLETE, captor.getValue().getType());
        assertTrue(captor.getValue().getMessage().contains("Os 2 jogadores"), captor.getValue().getMessage());
        service.confirm(7L, "ana", "bea", false);
        service.confirm(7L, "ana", "bea", true);
        verify(notifications, times(1)).save(any());
    }

    @Test
    void reminderGoesOnlyToUnconfirmedPlayersAndNotTwiceIn12Hours() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        assertThrows(ResponseStatusException.class, () -> service.remindUnpaid(7L, "ana"), "needs a payment method first");
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        service.confirm(7L, "ana", "rui", true);

        service.remindUnpaid(7L, "ana");
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("bea", captor.getValue().getUsername());
        assertTrue(captor.getValue().getMessage().contains("4,00 € por MB WAY para 912345678"), captor.getValue().getMessage());
        assertEquals(com.example.desporto24.enumeration.NotificationType.PAYMENT_REMINDER, captor.getValue().getType());

        assertThrows(ResponseStatusException.class, () -> service.remindUnpaid(7L, "ana"));
        assertThrows(ResponseStatusException.class, () -> service.remindUnpaid(7L, "rui"));
    }

    @Test
    void invalidNumbersAreRejected() {
        for (String bad : List.of("212345678", "94123456", "+44 7911 123456", "abc")) {
            assertThrows(ResponseStatusException.class, () -> SessionPaymentService.normalisePhone(bad), bad);
        }
        assertEquals("961234567", SessionPaymentService.normalisePhone("00351 96 123 45 67"));
    }

    @Test
    void playerClaimsAndOrganiserConfirms() {
        var claimed = service.claim(7L, "rui", true);
        assertNotNull(claimed.me().claimedAt());
        assertNull(claimed.me().confirmedAt());
        assertEquals(0, claimed.confirmedCount(), "a claim is not a confirmation");

        var confirmed = service.confirm(7L, "ana", "RUI", true);
        assertEquals(1, confirmed.confirmedCount());
        var rui = confirmed.players().stream().filter(p -> p.username().equals("rui")).findFirst().orElseThrow();
        assertNotNull(rui.claimedAt());
        assertNotNull(rui.confirmedAt());

        assertThrows(ResponseStatusException.class, () -> service.confirm(7L, "rui", "bea", true));
        assertThrows(ResponseStatusException.class, () -> service.confirm(7L, "ana", "ana", true));
        assertThrows(ResponseStatusException.class, () -> service.claim(7L, "ana", true));

        service.confirm(7L, "ana", "rui", false);
        service.claim(7L, "rui", false);
        assertTrue(store.isEmpty(), "undoing both removes the row");
    }

    @Test
    void previousGameOfTheSeriesListsWhoStillOwes() {
        Session current = sessions.findById(7L).orElseThrow();
        current.setRecurrenceSeriesId("serie");
        current.setGameDate(new Date(System.currentTimeMillis() + 7 * 86_400_000L));
        Session previous = new Session();
        previous.setId(6L);
        previous.setProfile(current.getProfile());
        previous.setSport("Futsal");
        previous.setPriceAmount(new BigDecimal("4.00"));
        previous.setGameDate(new Date(System.currentTimeMillis() - 86_400_000L));
        when(sessions.findByRecurrenceSeriesIdOrderByGameDateAsc("serie")).thenReturn(List.of(previous, current));
        Profile ana = current.getProfile();
        Profile rui = profiles.findUserByUsername("rui").orElseThrow();
        Profile bea = profiles.findUserByUsername("bea").orElseThrow();
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(6L, ParticipantState.ACTIVE))
                .thenReturn(List.of(participant(60, ana), participant(61, rui), participant(62, bea)));
        SessionParticipantPayment paid = new SessionParticipantPayment();
        paid.setParticipantId(61L);
        paid.setConfirmedAt(java.time.Instant.now());
        store.put(61L, paid);

        var result = service.previousUnpaid(7L, "ana");
        assertEquals(6L, result.sessionId());
        assertEquals(List.of("bea"), result.unpaid());
        assertThrows(ResponseStatusException.class, () -> service.previousUnpaid(7L, "rui"));

        previous.setPriceAmount(BigDecimal.ZERO);
        assertTrue(service.previousUnpaid(7L, "ana").unpaid().isEmpty(), "free games owe nothing");
    }

    @Test
    void dueListShowsOpenUnpaidGamesForPlayersOnly() {
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        Session game = sessions.findById(7L).orElseThrow();
        game.setStatus(com.example.desporto24.enumeration.SessionStatus.OPEN);
        java.time.Instant now = java.time.Instant.parse("2026-12-10T16:30:00Z");
        game.setGameDate(java.util.Date.from(now.minus(java.time.Duration.ofMinutes(90))));
        SessionParticipant rui = participants.findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE).get(1);
        rui.setSession(game);
        when(participants.findByProfileAndStateWithGameBetween(org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.eq(ParticipantState.ACTIVE), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(List.of(rui));
        var due = service.dueFor("rui", now);
        assertEquals(1, due.size());
        assertEquals(7L, due.getFirst().sessionId());
        // Open from the start: 30 minutes in, it is already on the card.
        game.setGameDate(java.util.Date.from(now.minus(java.time.Duration.ofMinutes(30))));
        assertEquals(1, service.dueFor("rui", now).size());
        // Not yet open: the game starts in 30 minutes.
        game.setGameDate(java.util.Date.from(now.plus(java.time.Duration.ofMinutes(30))));
        assertTrue(service.dueFor("rui", now).isEmpty());
        // Already said they paid.
        game.setGameDate(java.util.Date.from(now.minus(java.time.Duration.ofMinutes(90))));
        game.setGameDate(java.util.Date.from(now.minus(java.time.Duration.ofMinutes(90))));
        SessionParticipantPayment row = new SessionParticipantPayment();
        row.setParticipantId(20L); row.setClaimedAt(now);
        store.put(20L, row);
        assertTrue(service.dueFor("rui", now).isEmpty());
    }

    @Test
    void playersTheOrganiserMarkedPaidGetNoReminder() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        sessions.findById(7L).orElseThrow().setGameDate(new java.util.Date(System.currentTimeMillis() - 2 * 3_600_000L));
        // Organiser confirms both without either tapping "Já paguei" (e.g. paid in cash).
        service.confirm(7L, "ana", "rui", true);
        service.confirm(7L, "ana", "bea", true);
        clearInvocations(notifications);
        assertEquals(0, service.sendPostGameReminder(7L, java.time.Instant.now()), "nobody left to remind");
        verify(notifications, never()).save(any());
    }

    @Test
    void afterTheGameOnlyUnpaidPlayersAreRemindedOnce() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        service.claim(7L, "rui", true);
        clearInvocations(notifications);

        assertEquals(1, service.sendPostGameReminder(7L, java.time.Instant.now()));
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("bea", captor.getValue().getUsername());
        assertTrue(captor.getValue().getMessage().contains("4,00 € por MB WAY"), captor.getValue().getMessage());
        assertEquals(0, service.sendPostGameReminder(7L, java.time.Instant.now()), "only once per game");
    }

    @Test
    void inPersonGamesAskPlayersIfTheyPaidAndGuestsAreListedToTheOrganiserWithAPaymentLink() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        var guestRepo = mock(com.example.desporto24.repository.session.SessionGuestRequestRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guestRequests", guestRepo);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "payTokens", new GuestPayTokens("test-secret"));
        var guest = new com.example.desporto24.model.session.SessionGuestRequest();
        guest.setId(55L);
        guest.setDisplayName("Vasquinho");
        when(guestRepo.findBySessionIdAndStatusOrderByCreatedAtAsc(7L,
                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED)).thenReturn(List.of(guest));
        service.setMethod(7L, "ana", "IN_PERSON", null);
        clearInvocations(notifications);

        assertEquals(3, service.sendPostGameReminder(7L, java.time.Instant.now()), "rui, bea and the organiser (guest)");
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(3)).save(captor.capture());
        assertTrue(captor.getAllValues().stream().anyMatch(n -> "rui".equals(n.getUsername())
                && n.getSubject().startsWith("Já pagaste o jogo de") && n.getMessage().contains("Já paguei")));
        assertTrue(captor.getAllValues().stream().anyMatch(n -> "ana".equals(n.getUsername())
                && n.getSubject().equals("1 convidado sem conta ainda não pagou") && n.getMessage().startsWith("Vasquinho.")));

        var row = service.get(7L, "ana").players().stream().filter(p -> p.guest()).findFirst().orElseThrow();
        assertNotNull(row.payToken(), "the organiser can send the guest a personal payment link");
        assertEquals(55L, new GuestPayTokens("test-secret").verify(7L, row.payToken()));
        assertNull(new GuestPayTokens("test-secret").verify(8L, row.payToken()), "not valid for another game");
        assertNull(new GuestPayTokens("other").verify(7L, row.payToken()), "cannot be forged");
    }

    @Test
    void owingAnInAppPaymentBlocksJoiningAndCreatingGames() {
        setup = new SessionPaymentSetup();
        setup.setSessionId(7L);
        setup.setMethod("ONLINE");
        Session past = sessions.findById(7L).orElseThrow();
        past.setSport("Futsal");
        past.setGameDate(new java.util.Date(System.currentTimeMillis() - 30 * 3_600_000L));
        Profile rui = profiles.findUserByUsername("rui").orElseThrow();
        SessionParticipant mine = participant(20, rui);
        mine.setSession(past);
        when(participants.findByProfileIdAndStateOrderByJoinedAtAsc(2L, ParticipantState.ACTIVE)).thenReturn(List.of(mine));
        Session next = new Session();
        next.setId(8L);
        next.setProfile(past.getProfile());
        when(sessions.findById(8L)).thenReturn(Optional.of(next));
        Session elsewhere = new Session();
        elsewhere.setId(9L);
        elsewhere.setProfile(profiles.findUserByUsername("bea").orElseThrow());
        when(sessions.findById(9L)).thenReturn(Optional.of(elsewhere));

        assertTrue(service.unpaidCheck(8L, "rui", java.time.Instant.now()).blocked());
        var ex = assertThrows(ResponseStatusException.class, () -> service.requireNothingOwed(8L, "rui"));
        assertTrue(ex.getReason().contains("Futsal, 4,00 €"), ex.getReason());
        // Any organiser: no sign-ups anywhere, and no creating games, until it is paid.
        assertTrue(service.unpaidCheck(9L, "rui", java.time.Instant.now()).blocked());
        assertTrue(service.unpaidCheck("rui", java.time.Instant.now()).blocked());
        var create = assertThrows(ResponseStatusException.class, () -> service.requireNothingOwedToCreate("rui"));
        assertTrue(create.getReason().contains("criares jogos"), create.getReason());

        // Under a day since the payment opened: not yet.
        past.setGameDate(new java.util.Date(System.currentTimeMillis() - 3 * 3_600_000L));
        assertFalse(service.unpaidCheck(8L, "rui", java.time.Instant.now()).blocked());
        past.setGameDate(new java.util.Date(System.currentTimeMillis() - 30 * 3_600_000L));

        // Not for MB WAY: the app cannot know.
        setup.setMethod("MBWAY");
        assertFalse(service.unpaidCheck(8L, "rui", java.time.Instant.now()).blocked());
        setup.setMethod("ONLINE");

        // Did not play: owes nothing.
        mine.setAttendanceStatus(com.example.desporto24.enumeration.AttendanceStatus.NO_SHOW);
        assertFalse(service.unpaidCheck(8L, "rui", java.time.Instant.now()).blocked());
        mine.setAttendanceStatus(null);

        // Paid: free to join.
        SessionParticipantPayment paid = new SessionParticipantPayment();
        paid.setParticipantId(20L);
        paid.setConfirmedAt(java.time.Instant.now());
        store.put(20L, paid);
        assertFalse(service.unpaidCheck(8L, "rui", java.time.Instant.now()).blocked());
        assertDoesNotThrow(() -> service.requireNothingOwed(8L, "rui"));
    }

    @Test
    void onlineGamesSayPayHere() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        setup = new com.example.desporto24.model.session.SessionPaymentSetup();
        setup.setSessionId(7L);
        setup.setMethod("ONLINE");
        clearInvocations(notifications);
        assertEquals(2, service.sendPostGameReminder(7L, java.time.Instant.now()));
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(2)).save(captor.capture());
        assertTrue(captor.getValue().getMessage().startsWith("Paga aqui 4,00 €"), captor.getValue().getMessage());
    }

    @Test
    void theOrganiserHearsWhenAPlayerSaysTheyPaid() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        service.claim(7L, "rui", true);
        service.claim(7L, "rui", true);
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("ana", captor.getValue().getUsername());
        assertTrue(captor.getValue().getSubject().contains("@rui diz que pagou"));
    }

    @Test
    void notReceivedClearsTheClaimAndTellsThePlayer() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        service.claim(7L, "rui", true);
        clearInvocations(notifications);

        var after = service.notReceived(7L, "ana", "rui");
        var rui = after.players().stream().filter(p -> "rui".equals(p.username())).findFirst().orElseThrow();
        org.junit.jupiter.api.Assertions.assertNull(rui.claimedAt());
        org.junit.jupiter.api.Assertions.assertNull(rui.confirmedAt());
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("rui", captor.getValue().getUsername());
        assertTrue(captor.getValue().getMessage().contains("ainda não recebeu"), captor.getValue().getMessage());

        // Nothing to undo: no second message.
        clearInvocations(notifications);
        service.notReceived(7L, "ana", "rui");
        verify(notifications, never()).save(any());
        // Only the organiser may say it.
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.notReceived(7L, "bea", "rui"));
    }

    @Test
    void remindersWaitForTheMorning() {
        assertFalse(PostGamePaymentReminderJob.daytime(java.time.Instant.parse("2026-11-27T23:30:00Z")));
        assertFalse(PostGamePaymentReminderJob.daytime(java.time.Instant.parse("2026-11-28T08:59:00Z")));
        assertTrue(PostGamePaymentReminderJob.daytime(java.time.Instant.parse("2026-11-28T09:00:00Z")));
        assertTrue(PostGamePaymentReminderJob.daytime(java.time.Instant.parse("2026-11-28T22:59:00Z")));
    }

    @Test
    void organiserMarksPlayersWhoConfirmedThroughWhatsAppAsPaid() {
        var guestRepo = mock(com.example.desporto24.repository.session.SessionGuestRequestRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guestRequests", guestRepo);
        var guest = new com.example.desporto24.model.session.SessionGuestRequest();
        guest.setId(55L);
        guest.setDisplayName("Vasquinho");
        when(guestRepo.findBySessionIdAndStatusOrderByCreatedAtAsc(7L,
                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED)).thenReturn(List.of(guest));

        var before = service.get(7L, "ana");
        org.junit.jupiter.api.Assertions.assertEquals(3, before.playerCount(), "rui, bea and the WhatsApp guest");
        var row = before.players().stream().filter(p -> p.guest()).findFirst().orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("Vasquinho", row.displayName());

        var after = service.confirm(7L, "ana", "guest:55", true);
        org.junit.jupiter.api.Assertions.assertEquals(1, after.confirmedCount());
        org.junit.jupiter.api.Assertions.assertNotNull(guest.getPaidConfirmedAt());
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> service.confirm(7L, "ana", "guest:999", true));
    }

    @Test
    void organiserMarksEveryoneAsPaidAndCanUndoOnlyThoseOnes() {
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        service.confirm(7L, "ana", "rui", true);
        var all = service.confirmMany(7L, "ana", null, true);
        assertEquals(2, all.players().stream().filter(p -> p.confirmedAt() != null).count());
        var undo = service.confirmMany(7L, "ana", List.of("bea"), false);
        assertNotNull(undo.players().stream().filter(p -> p.username().equals("rui")).findFirst().orElseThrow().confirmedAt(),
                "undo only touches the players that were just marked");
        assertNull(undo.players().stream().filter(p -> p.username().equals("bea")).findFirst().orElseThrow().confirmedAt());
        assertThrows(ResponseStatusException.class, () -> service.confirmMany(7L, "rui", null, true));
    }

    @Test
    void playersMarkedAbsentDoNotPayNorGetReminded() {
        var notifications = mock(com.example.desporto24.repository.NotificationsRepository.class);
        when(notifications.save(any())).thenAnswer(x -> x.getArgument(0));
        org.springframework.test.util.ReflectionTestUtils.setField(service, "notifications", notifications);
        participants.findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE).stream()
                .filter(p -> p.getProfile().getUsername().equals("bea")).findFirst().orElseThrow()
                .setAttendanceStatus(com.example.desporto24.enumeration.AttendanceStatus.NO_SHOW);
        service.setMethod(7L, "ana", "MBWAY", "912345678");
        service.remindUnpaid(7L, "ana");
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.desporto24.register.Notifications.Notifications.class);
        verify(notifications, times(1)).save(captor.capture());
        assertEquals("rui", captor.getValue().getUsername(), "only who played is asked to pay");
        assertFalse(SessionPaymentService.played(participants.findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE).get(2)));
    }

    // ---- automatic follow-ups (day after and three days after the game, then a summary to the organiser)

    private static final java.time.Instant GAME = java.time.Instant.parse("2026-12-20T20:00:00Z");

    private void paidGame(String method) {
        Session session = sessions.findById(7L).orElseThrow();
        session.setSport("Futsal");
        session.setGameDate(java.util.Date.from(GAME));
        setup = new SessionPaymentSetup();
        setup.setSessionId(7L);
        setup.setMethod(method);
        setup.setMbwayPhone("912345678");
        setup.setUpdatedAt(GAME);
        setup.setPostGameReminderAt(GAME.plusSeconds(3600));
    }

    @Test
    void inAppPaymentsGetTwoFollowUpsAndThenOneSummaryToTheOrganiser() {
        paidGame("ONLINE");
        java.time.Instant dayAfter = java.time.Instant.parse("2026-12-21T19:00:00Z");
        java.time.Instant threeDaysAfter = java.time.Instant.parse("2026-12-23T19:00:00Z");
        assertEquals(dayAfter, SessionPaymentService.followUpDue(sessions.findById(7L).orElseThrow(), 1));
        assertEquals(threeDaysAfter, SessionPaymentService.followUpDue(sessions.findById(7L).orElseThrow(), 2));

        assertEquals(0, service.sendFollowUp(7L, dayAfter.minusSeconds(60)), "not before 19:00 the day after");
        assertEquals(2, service.sendFollowUp(7L, dayAfter), "rui and bea still owe");
        assertEquals(0, service.sendFollowUp(7L, dayAfter.plusSeconds(600)), "the same stage never repeats");
        assertEquals(0, service.sendFollowUp(7L, threeDaysAfter.minusSeconds(60)));

        SessionParticipantPayment paid = new SessionParticipantPayment();
        paid.setParticipantId(30L);
        paid.setConfirmedAt(threeDaysAfter.minusSeconds(3600));
        store.put(30L, paid);
        assertEquals(2, service.sendFollowUp(7L, threeDaysAfter), "only rui now, plus the organiser's summary");
        assertNotNull(setup.getOrganiserSummaryAt());
        assertEquals(0, service.sendFollowUp(7L, threeDaysAfter.plusSeconds(86_400)), "nothing after the second");
    }

    @Test
    void otherWaysToPayOnlyFollowUpOnceTheOrganiserMarksWhoPaid() {
        paidGame("MBWAY");
        java.time.Instant dayAfter = java.time.Instant.parse("2026-12-21T19:00:00Z");
        assertEquals(0, service.sendFollowUp(7L, dayAfter), "nobody marked: «not paid» is unknown, so nothing is sent");

        paidGame("MBWAY");
        SessionParticipantPayment bea = new SessionParticipantPayment();
        bea.setParticipantId(30L);
        bea.setConfirmedAt(dayAfter.minusSeconds(3600));
        store.put(30L, bea);
        SessionParticipantPayment rui = new SessionParticipantPayment();
        rui.setParticipantId(20L);
        rui.setClaimedAt(dayAfter.minusSeconds(7200));
        store.put(20L, rui);
        assertEquals(0, service.sendFollowUp(7L, dayAfter), "bea confirmed and rui said «já paguei»: nobody owes");

        store.remove(20L);
        paidGame("MBWAY");
        assertEquals(1, service.sendFollowUp(7L, dayAfter), "rui still owes");
    }

    @Test
    void organiserCanTurnFollowUpsOffAndOldGamesAreLeftAlone() {
        paidGame("ONLINE");
        assertThrows(ResponseStatusException.class, () -> service.setAutoReminders(7L, "rui", true));
        assertEquals(Boolean.TRUE, service.setAutoReminders(7L, "ana", true).autoRemindersOff());
        assertEquals(0, service.sendFollowUp(7L, java.time.Instant.parse("2026-12-21T19:00:00Z")));

        paidGame("ONLINE");
        assertEquals(0, service.sendFollowUp(7L, GAME.plus(java.time.Duration.ofDays(11))));
        assertNotNull(setup.getFollowUp2At(), "a game older than 10 days is closed for follow-ups");
    }

    @Test
    void aReminderSentByHandInTheLast12HoursSkipsTheRound() {
        paidGame("ONLINE");
        java.time.Instant dayAfter = java.time.Instant.parse("2026-12-21T19:00:00Z");
        setup.setLastReminderAt(dayAfter.minusSeconds(3600));
        assertEquals(0, service.sendFollowUp(7L, dayAfter));
        assertNotNull(setup.getFollowUp1At(), "the stage still counts as done");
    }

    @Test
    void neverSendsTwoFollowUpsCloseTogetherOrCatchesUpOldGamesInABurst() {
        paidGame("ONLINE");
        java.time.Instant late = java.time.Instant.parse("2026-12-24T10:00:00Z");
        assertEquals(0, service.sendFollowUp(7L, late), "first seen days later: the day-after one is skipped");
        assertNotNull(setup.getFollowUp1At());
        assertEquals(0, service.sendFollowUp(7L, late.plusSeconds(600)), "and the next one waits 20 hours");
        assertEquals(3, service.sendFollowUp(7L, late.plus(java.time.Duration.ofHours(21))), "rui, bea and the summary");
    }
}
