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
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * "Quem já pagou?" for paid sessions. Players pay the organiser directly by
 * MB WAY (outside Jynlo); Jynlo only shows where to pay and keeps the list.
 * - the organiser's MB WAY number is visible only to the organiser and active players;
 * - a player can say "já paguei"; only the organiser confirms the money arrived;
 * - only the organiser sees everyone's status; players see their own and the totals.
 */
@Service
@RequiredArgsConstructor
public class SessionPaymentService {

    public record Mine(Instant claimedAt, Instant confirmedAt) {}
    /** Players who confirmed through the WhatsApp link have no account: username is "guest:<id>". */
    /** paidOnline: paid inside the app (Stripe), so the organiser can refund it from the list. */
    /** payToken: guests only, organiser only, while unpaid: the guest's personal payment link (see GuestPayTokens). */
    public record Player(String username, String profilePicUrl, Instant claimedAt, Instant confirmedAt,
                         String displayName, boolean guest, boolean paidOnline, String payToken) {
        public Player(String username, String profilePicUrl, Instant claimedAt, Instant confirmedAt,
                      String displayName, boolean guest, boolean paidOnline) {
            this(username, profilePicUrl, claimedAt, confirmedAt, displayName, guest, paidOnline, null);
        }
        public Player(String username, String profilePicUrl, Instant claimedAt, Instant confirmedAt,
                      String displayName, boolean guest) {
            this(username, profilePicUrl, claimedAt, confirmedAt, displayName, guest, false);
        }
        public Player(String username, String profilePicUrl, Instant claimedAt, Instant confirmedAt) {
            this(username, profilePicUrl, claimedAt, confirmedAt, username, false);
        }
    }
    public record Payments(BigDecimal priceAmount, boolean organiser, String method, String mbwayPhone,
                           Mine me, int confirmedCount, int playerCount, List<Player> players,
                           Instant lastReminderAt, Payee payee, Instant payOpensAt,
                           String iban, String ibanHolder, Boolean autoRemindersOff) {
        public Payments(BigDecimal priceAmount, boolean organiser, String method, String mbwayPhone,
                        Mine me, int confirmedCount, int playerCount, List<Player> players,
                        Instant lastReminderAt, Payee payee, Instant payOpensAt, String iban, String ibanHolder) {
            this(priceAmount, organiser, method, mbwayPhone, me, confirmedCount, playerCount,
                    players, lastReminderAt, payee, payOpensAt, iban, ibanHolder, null);
        }
        public Payments(BigDecimal priceAmount, boolean organiser, String method, String mbwayPhone,
                        Mine me, int confirmedCount, int playerCount, List<Player> players,
                        Instant lastReminderAt, Payee payee, Instant payOpensAt) {
            this(priceAmount, organiser, method, mbwayPhone, me, confirmedCount, playerCount,
                    players, lastReminderAt, payee, payOpensAt, null, null);
        }
        public Payments(BigDecimal priceAmount, boolean organiser, String method, String mbwayPhone,
                        Mine me, int confirmedCount, int playerCount, List<Player> players,
                        Instant lastReminderAt, Payee payee) {
            this(priceAmount, organiser, method, mbwayPhone, me, confirmedCount, playerCount,
                    players, lastReminderAt, payee, null);
        }
        public Payments(BigDecimal priceAmount, boolean organiser, String method, String mbwayPhone,
                        Mine me, int confirmedCount, int playerCount, List<Player> players,
                        Instant lastReminderAt) {
            this(priceAmount, organiser, method, mbwayPhone, me, confirmedCount, playerCount,
                    players, lastReminderAt, null);
        }
    }
    /** Who receives the money, so players know who the MB WAY number belongs to. */
    public record Payee(String username, String fullName, String profilePicUrl) {}

    /** Who still owes the previous game, shown before the next list opens. */
    public record PreviousUnpaid(Long sessionId, Instant gameDate, String sport, List<String> unpaid) {}

    public static final String MBWAY = "MBWAY";
    public static final String IN_PERSON = "IN_PERSON";
    /** Paid inside Jynlo (MB WAY or card, through the organiser's Stripe account): marked paid on its own. */
    public static final String ONLINE = "ONLINE";
    /** Bank transfer to the organiser's IBAN, outside the app: "Já paguei" and the organiser confirms. */
    public static final String TRANSFER = "TRANSFER";
    static final java.time.Duration REMINDER_GAP = java.time.Duration.ofHours(12);

    private final SessionRepository sessions;
    private final ProfileRepository profiles;
    private final SessionParticipantRepository participants;
    private final SessionPaymentSetupRepository setups;
    private final SessionParticipantPaymentRepository payments;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.NotificationsRepository notifications;

    /** Optional so tests can build the service without it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionGuestRequestRepository guestRequests;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private NotificationPreferencesService preferences;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher pushEvents;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.example.desporto24.service.payment.OnlinePaymentService online;

    /** Optional so tests can build the service without it: refunded games never count as owed. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.payment.SessionOnlinePaymentRepository onlineRows;

    /** How long an in-app payment may stay open before it holds back new sign-ups. */
    public static final java.time.Duration UNPAID_GRACE = java.time.Duration.ofHours(24);

    /** Games paid in the app still owed ({@code blocking}); {@code others} is kept empty for older apps. */
    public record UnpaidCheck(List<DuePayment> blocking, List<DuePayment> others) {
        public boolean blocked() { return !blocking.isEmpty(); }
    }

    @Transactional(readOnly = true)
    public UnpaidCheck unpaidCheck(Long targetSessionId, String username, Instant now) {
        return new UnpaidCheck(owedInApp(username, targetSessionId, now), List.of());
    }

    /** Before creating a game: the same games owed (paying them is what unblocks it). */
    @Transactional(readOnly = true)
    public UnpaidCheck unpaidCheck(String username, Instant now) {
        return new UnpaidCheck(owedInApp(username, null, now), List.of());
    }

    /**
     * Games paid in the app that this player still owes: payment open for more than a day, they played,
     * not paid, not refunded. Until they are paid the player cannot join or create games (the rest of the app works).
     */
    private List<DuePayment> owedInApp(String username, Long exceptSessionId, Instant now) {
        Profile me = profiles.findUserByUsername(username).orElse(null);
        if (me == null) return List.of();
        List<DuePayment> owed = new java.util.ArrayList<>();
        Instant oldest = now.minus(java.time.Duration.ofDays(60));
        for (SessionParticipant p : participants.findByProfileIdAndStateOrderByJoinedAtAsc(
                me.getId(), com.example.desporto24.enumeration.ParticipantState.ACTIVE)) {
            Session s = p.getSession();
            if (s == null || s.getId() == null || s.getId().equals(exceptSessionId) || s.getGameDate() == null) continue;
            if (isOrganiser(s, me) || !played(p)) continue;
            if (s.getStatus() == com.example.desporto24.enumeration.SessionStatus.CANCELLED) continue;
            if (s.getPriceAmount() == null || s.getPriceAmount().signum() <= 0) continue;
            Instant start = s.getGameDate().toInstant();
            Instant opens = payOpensAt(s);
            if (start.isBefore(oldest) || opens == null || opens.plus(UNPAID_GRACE).isAfter(now)) continue;
            SessionPaymentSetup setup = setups.findById(s.getId()).orElse(null);
            if (setup == null || !ONLINE.equals(setup.getMethod())) continue;
            var row = payments.findById(p.getId()).orElse(null);
            if (row != null && (row.getClaimedAt() != null || row.getConfirmedAt() != null)) continue;
            if (onlineRows != null && !onlineRows.findByParticipantIdAndStatus(p.getId(),
                    com.example.desporto24.model.payment.SessionOnlinePayment.Status.REFUNDED).isEmpty()) continue;
            owed.add(new DuePayment(s.getId(), s.getSport(), start, s.getPriceAmount(), ONLINE, null));
        }
        return owed;
    }

    /** Join guard: owing an in-app payment holds back the sign-up. */
    public void requireNothingOwed(Long targetSessionId, String username) {
        refuseIfOwed(owedInApp(username, targetSessionId, Instant.now()), "te inscreveres noutros jogos");
    }

    /** Create guard: owing an in-app payment holds back creating games. */
    public void requireNothingOwedToCreate(String username) {
        refuseIfOwed(owedInApp(username, null, Instant.now()), "criares jogos");
    }

    private void refuseIfOwed(List<DuePayment> owed, String what) {
        if (owed.isEmpty()) return;
        DuePayment first = owed.getFirst();
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Tens um jogo por pagar ("
                + (first.sport() == null || first.sport().isBlank() ? "jogo" : first.sport().strip())
                + ", " + amountLabel(first.amount()) + "). Paga-o primeiro para " + what + ".");
    }

    @Transactional(readOnly = true)
    public Payments get(Long sessionId, String username) {
        Access access = access(sessionId, username);
        return view(access);
    }

    /**
     * Organiser only: how players pay. MBWAY needs the organiser's number;
     * IN_PERSON means on the day (cash or MB WAY there). Null method clears it.
     */
    @Transactional
    public Payments setMethod(Long sessionId, String username, String method, String phone) {
        return setMethod(sessionId, username, method, phone, null, null);
    }

    @Transactional
    public Payments setMethod(Long sessionId, String username, String method, String phone,
                              String iban, String ibanHolder) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode escolher como se paga");
        if (method == null || method.isBlank()) {
            if (setups.existsById(sessionId)) setups.deleteById(sessionId);
            return view(access);
        }
        if (!MBWAY.equals(method) && !IN_PERSON.equals(method) && !ONLINE.equals(method) && !TRANSFER.equals(method)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Forma de pagamento inválida");
        }
        if (ONLINE.equals(method) && (online == null || !online.organiserCanReceive(username))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ativa primeiro os pagamentos na app");
        }
        SessionPaymentSetup setup = setups.findById(sessionId).orElseGet(() -> {
            SessionPaymentSetup fresh = new SessionPaymentSetup();
            fresh.setSessionId(sessionId);
            return fresh;
        });
        setup.setMethod(method);
        setup.setMbwayPhone(MBWAY.equals(method) ? normalisePhone(phone == null ? "" : phone) : null);
        setup.setIban(TRANSFER.equals(method) ? com.example.desporto24.service.payment.Iban.normalise(iban) : null);
        setup.setIbanHolder(TRANSFER.equals(method) ? com.example.desporto24.service.payment.Iban.holder(ibanHolder) : null);
        setup.setUpdatedAt(Instant.now());
        setups.save(setup);
        return view(access);
    }

    /**
     * Organiser only: in-app (and push) reminder to every player not yet confirmed.
     * At most once every 12 hours per session, so it never turns into spam.
     */
    @Transactional
    public Payments remindUnpaid(Long sessionId, String username) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode lembrar os pagamentos");
        SessionPaymentSetup setup = setups.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Escolhe primeiro como se paga"));
        Instant now = Instant.now();
        if (setup.getLastReminderAt() != null && setup.getLastReminderAt().plus(REMINDER_GAP).isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Já enviaste um lembrete há menos de 12 horas");
        }
        List<SessionParticipant> players = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && !isOrganiser(access.session(), p.getProfile()))
                .toList();
        Map<Long, SessionParticipantPayment> rows = payments
                .findAllById(players.stream().map(SessionParticipant::getId).toList())
                .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
        String amount = amountLabel(access.session().getPriceAmount());
        String how = ONLINE.equals(setup.getMethod()) ? " na app, por MB WAY ou cartão"
                : MBWAY.equals(setup.getMethod()) && setup.getMbwayPhone() != null
                ? " por MB WAY para " + setup.getMbwayPhone()
                : TRANSFER.equals(setup.getMethod()) && setup.getIban() != null
                ? " por transferência para o IBAN " + com.example.desporto24.service.payment.Iban.grouped(setup.getIban())
                : " ao organizador";
        for (SessionParticipant player : players) {
            SessionParticipantPayment row = rows.get(player.getId());
            if (row != null && row.getConfirmedAt() != null) continue;
            notify(player.getProfile(), access.session(), "Falta pagar o jogo de " + sport(access.session()),
                    "Paga " + amount + how + (ONLINE.equals(setup.getMethod())
                            ? ". Fica marcado como pago automaticamente."
                            : ". Quando pagares, marca \"Já paguei\" na sessão."));
        }
        setup.setLastReminderAt(now);
        setups.save(setup);
        return view(access);
    }

    /**
     * After the game: one notification to every player who has not paid yet, pointing to the
     * organiser's MB WAY number. Sent once per game (postGameReminderAt).
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private GuestPayTokens payTokens;

    /**
     * After the game, once per game (postGameReminderAt): every player with an account who has not paid is
     * reminded, worded for how the game is paid (MB WAY or transfer to the organiser, «paga aqui» in the app,
     * or «já pagaste?» when it is paid in person). Guests have no account to notify: the organiser is told who
     * they are, and the payment list gives a personal payment link to send to each.
     */
    @Transactional
    public int sendPostGameReminder(Long sessionId, Instant now) {
        SessionPaymentSetup setup = setups.findById(sessionId).orElse(null);
        Session session = sessions.findById(sessionId).orElse(null);
        if (setup == null || session == null || setup.getPostGameReminderAt() != null) return 0;
        setup.setPostGameReminderAt(now);
        setups.save(setup);
        if (session.getPriceAmount() == null || session.getPriceAmount().signum() <= 0) return 0;
        String method = setup.getMethod();
        boolean transfer = TRANSFER.equals(method) && setup.getIban() != null;
        boolean mbway = MBWAY.equals(method) && setup.getMbwayPhone() != null;
        boolean online = ONLINE.equals(method);
        boolean inPerson = IN_PERSON.equals(method);
        if (!transfer && !mbway && !online && !inPerson) return 0;
        String amount = amountLabel(session.getPriceAmount());
        String game = sport(session);
        List<SessionParticipant> players = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && !isOrganiser(session, p.getProfile()))
                .toList();
        Map<Long, SessionParticipantPayment> rows = payments
                .findAllById(players.stream().map(SessionParticipant::getId).toList())
                .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
        int sent = 0;
        for (SessionParticipant player : players) {
            SessionParticipantPayment row = rows.get(player.getId());
            if (row != null && (row.getClaimedAt() != null || row.getConfirmedAt() != null)) continue;
            if (inPerson) {
                notify(player.getProfile(), session, "Já pagaste o jogo de " + game + "?",
                        "Se já pagaste " + amount + " ao organizador, toca aqui e marca «Já paguei».");
            } else if (online) {
                notify(player.getProfile(), session, "Já podes pagar o jogo de " + game,
                        "Paga aqui " + amount + ", por MB WAY ou cartão. Ficas marcado como pago automaticamente.");
            } else {
                notify(player.getProfile(), session, "Já podes pagar o jogo de " + game,
                        "Toca aqui para pagar " + amount
                                + (transfer ? " por transferência ao organizador." : " por MB WAY ao organizador."));
            }
            sent++;
        }
        List<String> unpaidGuests = approvedGuests(sessionId).stream()
                .filter(g -> g.getPaidConfirmedAt() == null)
                .map(com.example.desporto24.model.session.SessionGuestRequest::getDisplayName)
                .toList();
        Profile organiser = session.getProfile();
        if (!unpaidGuests.isEmpty() && organiser != null) {
            String names = unpaidGuests.size() <= 4 ? String.join(", ", unpaidGuests)
                    : String.join(", ", unpaidGuests.subList(0, 4)) + " e mais " + (unpaidGuests.size() - 4);
            notify(organiser, session, unpaidGuests.size() == 1 ? "1 convidado sem conta ainda não pagou"
                            : unpaidGuests.size() + " convidados sem conta ainda não pagaram",
                    names + ". Não recebem avisos da Jynlo: reenvia-lhes o link do convite, que agora mostra como pagar.");
            sent++;
        }
        return sent;
    }

    private static final java.time.ZoneId LISBON = java.time.ZoneId.of("Europe/Lisbon");
    /** Follow-ups stop for games older than this: a late reminder about a game from weeks ago helps nobody. */
    public static final java.time.Duration FOLLOW_UP_WINDOW = java.time.Duration.ofDays(10);
    static final java.time.Duration MIN_FOLLOW_UP_GAP = java.time.Duration.ofHours(20);

    /** Follow-up 1 is due the day after the game at 19:00 (Lisbon); follow-up 2 three days after, same time. */
    public static Instant followUpDue(Session session, int stage) {
        java.time.LocalDate day = session.getGameDate().toInstant().atZone(LISBON).toLocalDate();
        return day.plusDays(stage == 1 ? 1 : 3).atTime(19, 0).atZone(LISBON).toInstant();
    }

    /**
     * Automatic follow-ups for players who still owe, at most two after the first reminder: the day after the
     * game and three days after, then the organiser gets one summary. Only players with nothing marked (no
     * «já paguei», not confirmed, not paid in the app). In-app payments are always known; MB WAY, transfer and
     * in-person games only once the organiser has started marking who paid — otherwise everyone would look unpaid.
     * Each stage is recorded before sending, so it never repeats; the organiser can turn it off per game.
     */
    @Transactional
    public int sendFollowUp(Long sessionId, Instant now) {
        SessionPaymentSetup setup = setups.findById(sessionId).orElse(null);
        Session session = sessions.findById(sessionId).orElse(null);
        if (setup == null || session == null || session.getGameDate() == null
                || setup.getPostGameReminderAt() == null || setup.getFollowUp2At() != null) return 0;
        boolean stale = session.getGameDate().toInstant().plus(FOLLOW_UP_WINDOW).isBefore(now);
        boolean off = setup.isAutoRemindersOff() || stale
                || session.getStatus() == com.example.desporto24.enumeration.SessionStatus.CANCELLED
                || session.getPriceAmount() == null || session.getPriceAmount().signum() <= 0;
        if (off) {
            if (stale) { setup.setFollowUp2At(now); setups.save(setup); }
            return 0;
        }
        int stage;
        if (setup.getFollowUp1At() == null) {
            Instant due1 = followUpDue(session, 1);
            if (now.isBefore(due1)) return 0;
            setup.setFollowUp1At(now);
            // Games that already ended days ago when this started: no catch-up burst, only the later one.
            if (now.isAfter(due1.plus(java.time.Duration.ofHours(24)))) { setups.save(setup); return 0; }
            stage = 1;
        } else {
            // Never two follow-ups close together: at least 20 hours after the previous one.
            if (now.isBefore(followUpDue(session, 2)) || now.isBefore(setup.getFollowUp1At().plus(MIN_FOLLOW_UP_GAP))) return 0;
            stage = 2;
            setup.setFollowUp2At(now);
        }
        setups.save(setup);
        String method = setup.getMethod();
        boolean online = ONLINE.equals(method);
        List<SessionParticipant> players = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && !isOrganiser(session, p.getProfile()))
                .toList();
        Map<Long, SessionParticipantPayment> rows = payments
                .findAllById(players.stream().map(SessionParticipant::getId).toList())
                .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
        List<com.example.desporto24.model.session.SessionGuestRequest> guests = approvedGuests(sessionId);
        boolean tracked = rows.values().stream().anyMatch(r -> r.getConfirmedAt() != null)
                || guests.stream().anyMatch(g -> g.getPaidConfirmedAt() != null);
        if (!online && !tracked) return 0;
        java.util.Set<Long> paidOnline = online && this.online != null ? this.online.paidOnline(sessionId) : java.util.Set.of();
        List<SessionParticipant> owing = players.stream().filter(p -> {
            SessionParticipantPayment row = rows.get(p.getId());
            return !paidOnline.contains(p.getId())
                    && (row == null || (row.getClaimedAt() == null && row.getConfirmedAt() == null));
        }).toList();
        long guestsOwing = guests.stream().filter(g -> g.getPaidConfirmedAt() == null).count();
        // The organiser reminded by hand in the last 12 hours: skip this round, it would only repeat it.
        boolean justReminded = setup.getLastReminderAt() != null && setup.getLastReminderAt().plus(REMINDER_GAP).isAfter(now);
        String amount = amountLabel(session.getPriceAmount());
        String game = sport(session);
        int sent = 0;
        if (!justReminded) {
            for (SessionParticipant player : owing) {
                String body = online
                        ? "Paga aqui " + amount + ", por MB WAY ou cartão. Ficas marcado como pago automaticamente."
                        : IN_PERSON.equals(method)
                        ? "Se já pagaste " + amount + " ao organizador, toca aqui e marca «Já paguei»."
                        : "Toca aqui para ver como pagar " + amount + ". Depois marca «Já paguei».";
                notify(player.getProfile(), session, "Ainda falta pagar o jogo de " + game, body);
                sent++;
            }
        }
        long stillOwing = owing.size() + guestsOwing;
        Profile organiser = session.getProfile();
        if (stage == 2 && stillOwing > 0 && organiser != null && setup.getOrganiserSummaryAt() == null) {
            setup.setOrganiserSummaryAt(now);
            setups.save(setup);
            String day = session.getGameDate().toInstant().atZone(LISBON)
                    .format(java.time.format.DateTimeFormatter.ofPattern("d/M"));
            notify(organiser, session, stillOwing == 1 ? "Falta 1 pagamento do jogo de " + game + " (" + day + ")"
                            : "Faltam " + stillOwing + " pagamentos do jogo de " + game + " (" + day + ")",
                    "Já foram lembrados 3 vezes. Abre a lista de pagamentos para marcar como pago ou lembrar outra vez.");
            sent++;
        }
        return sent;
    }

    /** Organiser: turn the automatic payment follow-ups off (or back on) for this game. */
    @Transactional
    public Payments setAutoReminders(Long sessionId, String username, boolean off) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode mudar os lembretes automáticos");
        SessionPaymentSetup setup = setups.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Escolhe primeiro como se paga"));
        setup.setAutoRemindersOff(off);
        setups.save(setup);
        return view(access);
    }

    /** Player: "já paguei" (true) or undo (false). Never confirms the payment. */
    @Transactional
    public Payments claim(Long sessionId, String username, boolean paid) {
        Access access = access(sessionId, username);
        if (access.mine() == null) throw forbidden("Só os jogadores inscritos podem indicar o pagamento");
        if (paid && !payOpen(access.session(), Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O pagamento abre quando o jogo começar.");
        }
        SessionParticipantPayment row = payments.findById(access.mine().getId()).orElseGet(() -> {
            SessionParticipantPayment fresh = new SessionParticipantPayment();
            fresh.setParticipantId(access.mine().getId());
            return fresh;
        });
        boolean newClaim = paid && row.getClaimedAt() == null && row.getConfirmedAt() == null;
        row.setClaimedAt(paid ? (row.getClaimedAt() == null ? Instant.now() : row.getClaimedAt()) : null);
        save(row);
        // Tell the organiser right away, so confirming is one tap from the notification.
        if (newClaim && access.session().getProfile() != null) {
            notify(access.session().getProfile(), access.session(),
                    "@" + access.actor().getUsername() + " diz que pagou",
                    "@" + access.actor().getUsername() + " diz que já pagou " + amountLabel(access.session().getPriceAmount())
                            + " do jogo de " + sport(access.session()) + ". Confirma quando vires o dinheiro.");
        }
        return view(access);
    }

    /** Organiser: the money arrived (true) or not (false) for one player. */
    @Transactional
    public Payments confirm(Long sessionId, String username, String playerUsername, boolean paid) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode confirmar pagamentos");
        if (playerUsername != null && playerUsername.startsWith("guest:")) {
            Long guestId;
            try { guestId = Long.valueOf(playerUsername.substring(6)); }
            catch (NumberFormatException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não inscrito nesta sessão"); }
            var guest = approvedGuests(sessionId).stream().filter(g -> guestId.equals(g.getId())).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não inscrito nesta sessão"));
            guest.setPaidConfirmedAt(paid ? (guest.getPaidConfirmedAt() == null ? Instant.now() : guest.getPaidConfirmedAt()) : null);
            guestRequests.save(guest);
            if (paid) notifyIfAllPaid(sessionId);
            return view(access);
        }
        SessionParticipant player = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && p.getProfile().getUsername() != null
                        && p.getProfile().getUsername().equalsIgnoreCase(playerUsername))
                .filter(p -> !isOrganiser(access.session(), p.getProfile()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não inscrito nesta sessão"));
        SessionParticipantPayment row = payments.findById(player.getId()).orElseGet(() -> {
            SessionParticipantPayment fresh = new SessionParticipantPayment();
            fresh.setParticipantId(player.getId());
            return fresh;
        });
        row.setConfirmedAt(paid ? (row.getConfirmedAt() == null ? Instant.now() : row.getConfirmedAt()) : null);
        save(row);
        if (paid) notifyIfAllPaid(sessionId);
        return view(access);
    }

    /**
     * Organiser: "Não recebi". Clears the player's "já paguei" (and any confirmation)
     * and tells them, so they check the MB WAY and mark it again once it is sent.
     */
    @Transactional
    public Payments notReceived(Long sessionId, String username, String playerUsername) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode confirmar pagamentos");
        SessionParticipant player = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && p.getProfile().getUsername() != null
                        && p.getProfile().getUsername().equalsIgnoreCase(playerUsername))
                .filter(p -> !isOrganiser(access.session(), p.getProfile()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não inscrito nesta sessão"));
        SessionParticipantPayment row = payments.findById(player.getId()).orElse(null);
        boolean hadClaim = row != null && (row.getClaimedAt() != null || row.getConfirmedAt() != null);
        if (row != null) {
            row.setClaimedAt(null);
            row.setConfirmedAt(null);
            save(row);
        }
        if (hadClaim) {
            notify(player.getProfile(), access.session(),
                    "O pagamento ainda não chegou",
                    "@" + access.actor().getUsername() + " ainda não recebeu os teus " + amountLabel(access.session().getPriceAmount())
                            + " do jogo de " + sport(access.session()) + ". Confirma no MB WAY e marca \"Já paguei\" quando enviares.");
        }
        return view(access);
    }

    /**
     * Organiser only. Marks every player (or only the usernames given) as paid or unpaid in one go.
     * Guests are addressed as "guest:{id}", the same key the payment list uses.
     */
    @Transactional
    public Payments confirmMany(Long sessionId, String username, java.util.List<String> only, boolean paid) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador pode confirmar pagamentos");
        java.util.Set<String> wanted = only == null || only.isEmpty() ? null : only.stream()
                .filter(java.util.Objects::nonNull).map(u -> u.trim().toLowerCase(java.util.Locale.ROOT))
                .collect(java.util.stream.Collectors.toSet());
        Instant now = Instant.now();
        for (var guest : approvedGuests(sessionId)) {
            if (wanted != null && !wanted.contains("guest:" + guest.getId())) continue;
            if (paid == (guest.getPaidConfirmedAt() != null)) continue;
            guest.setPaidConfirmedAt(paid ? now : null);
            guestRequests.save(guest);
        }
        for (SessionParticipant player : active(sessionId)) {
            if (player.getProfile() == null || player.getProfile().getUsername() == null) continue;
            if (isOrganiser(access.session(), player.getProfile())) continue;
            if (wanted != null && !wanted.contains(player.getProfile().getUsername().toLowerCase(java.util.Locale.ROOT))) continue;
            SessionParticipantPayment row = payments.findById(player.getId()).orElseGet(() -> {
                SessionParticipantPayment fresh = new SessionParticipantPayment();
                fresh.setParticipantId(player.getId());
                return fresh;
            });
            if (paid == (row.getConfirmedAt() != null)) continue;
            row.setConfirmedAt(paid ? now : null);
            save(row);
        }
        if (paid) notifyIfAllPaid(sessionId);
        return view(access);
    }

    /**
     * Organiser only. The previous game is the one before this in the same
     * recurring series or, without a series, the organiser's previous game in
     * the same community. Only paid games count; empty when nothing is owed.
     */
    @Transactional(readOnly = true)
    public PreviousUnpaid previousUnpaid(Long sessionId, String username) {
        Access access = access(sessionId, username);
        if (!access.organiser()) throw forbidden("Só o organizador vê os pagamentos em falta");
        Session current = access.session();
        Session previous = previousGame(current);
        if (previous == null || previous.getPriceAmount() == null
                || previous.getPriceAmount().signum() <= 0) {
            return new PreviousUnpaid(null, null, null, List.of());
        }
        List<SessionParticipant> players = active(previous.getId()).stream()
                .filter(p -> p.getProfile() != null && !isOrganiser(previous, p.getProfile()))
                .toList();
        Map<Long, SessionParticipantPayment> rows = payments
                .findAllById(players.stream().map(SessionParticipant::getId).toList())
                .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
        List<String> unpaid = players.stream()
                .filter(p -> rows.get(p.getId()) == null || rows.get(p.getId()).getConfirmedAt() == null)
                .map(p -> p.getProfile().getUsername())
                .toList();
        return new PreviousUnpaid(previous.getId(),
                previous.getGameDate() == null ? null : previous.getGameDate().toInstant(),
                previous.getSport(), unpaid);
    }

    private Session previousGame(Session current) {
        if (current.getGameDate() == null) return null;
        String series = current.getRecurrenceSeriesId();
        if (series != null && !series.isBlank()) {
            Session previous = null;
            for (Session game : sessions.findByRecurrenceSeriesIdOrderByGameDateAsc(series)) {
                if (game.getGameDate() != null && game.getGameDate().before(current.getGameDate())) previous = game;
            }
            if (previous != null) return previous;
        }
        if (current.getCommunity() == null || current.getProfile() == null) return null;
        return sessions.findFirstByCommunity_IdAndProfile_IdAndGameDateBeforeOrderByGameDateDesc(
                current.getCommunity().getId(), current.getProfile().getId(), current.getGameDate()).orElse(null);
    }

    /** Portuguese mobile numbers only: 9 digits starting with 91, 92, 93 or 96 (with or without +351). */
    public static String normalisePhone(String raw) {
        String digits = raw.replaceAll("[\\s.-]", "");
        if (digits.startsWith("+351")) digits = digits.substring(4);
        else if (digits.startsWith("00351")) digits = digits.substring(5);
        if (!digits.matches("9[1236][0-9]{7}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Indica um número de telemóvel português (9 dígitos, começa por 91, 92, 93 ou 96)");
        }
        return digits;
    }

    private record Access(Session session, Profile actor, boolean organiser, SessionParticipant mine) {}

    private Access access(Long sessionId, String username) {
        Session session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão não encontrada"));
        Profile actor = profiles.findUserByUsername(username)
                .orElseThrow(() -> forbidden("Conta não encontrada"));
        boolean organiser = isOrganiser(session, actor);
        SessionParticipant mine = organiser ? null : participants
                .findBySessionIdAndProfileIdAndState(sessionId, actor.getId(), ParticipantState.ACTIVE)
                .orElse(null);
        if (!organiser && mine == null) throw forbidden("Só quem está inscrito vê os pagamentos desta sessão");
        return new Access(session, actor, organiser, mine);
    }

    private Payments view(Access access) {
        Long sessionId = access.session().getId();
        List<SessionParticipant> players = active(sessionId).stream()
                .filter(p -> p.getProfile() != null && !isOrganiser(access.session(), p.getProfile()))
                .toList();
        Map<Long, SessionParticipantPayment> rows = payments
                .findAllById(players.stream().map(SessionParticipant::getId).toList())
                .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
        List<com.example.desporto24.model.session.SessionGuestRequest> guests = approvedGuests(sessionId);
        int confirmed = (int) players.stream()
                .filter(p -> rows.containsKey(p.getId()) && rows.get(p.getId()).getConfirmedAt() != null).count()
                + (int) guests.stream().filter(g -> g.getPaidConfirmedAt() != null).count();
        var setup = setups.findById(sessionId).orElse(null);
        // Players pay after the game: the MB WAY number appears then (the organiser always sees it).
        boolean showsDetails = setup != null && (access.organiser() || payOpen(access.session(), Instant.now()));
        String phone = showsDetails ? setup.getMbwayPhone() : null;
        Mine mine = null;
        if (access.mine() != null) {
            SessionParticipantPayment row = rows.get(access.mine().getId());
            mine = new Mine(row == null ? null : row.getClaimedAt(), row == null ? null : row.getConfirmedAt());
        }
        java.util.Set<Long> paidOnline = access.organiser() && online != null
                ? online.paidOnline(sessionId) : java.util.Set.of();
        java.util.Set<Long> guestsPaidOnline = access.organiser() && online != null
                ? online.guestsPaidOnline(sessionId) : java.util.Set.of();
        List<Player> list = !access.organiser() ? List.of() : java.util.stream.Stream.concat(players.stream().map(p -> {
            SessionParticipantPayment row = rows.get(p.getId());
            return new Player(p.getProfile().getUsername(), p.getProfile().getProfilePicUrl(),
                    row == null ? null : row.getClaimedAt(), row == null ? null : row.getConfirmedAt(),
                    p.getProfile().getUsername(), false, paidOnline.contains(p.getId()));
        }), guests.stream().map(g -> new Player("guest:" + g.getId(), null, null, g.getPaidConfirmedAt(),
                g.getDisplayName(), true, guestsPaidOnline.contains(g.getId()),
                g.getPaidConfirmedAt() == null && payTokens != null ? payTokens.issue(sessionId, g.getId()) : null))).toList();
        return new Payments(access.session().getPriceAmount(), access.organiser(),
                setup == null ? null : setup.getMethod(), phone, mine, confirmed, players.size() + guests.size(), list,
                access.organiser() && setup != null ? setup.getLastReminderAt() : null,
                payee(access.session()), payOpensAt(access.session()),
                showsDetails ? setup.getIban() : null, showsDetails ? setup.getIbanHolder() : null,
                access.organiser() && setup != null ? setup.isAutoRemindersOff() : null);
    }

    /**
     * "Todos pagaram": tells the organiser once, when the last player or guest of a paid game is marked paid
     * (in the app, or by the organiser for MB WAY, transfer or in person). Never fails the payment itself.
     */
    @Transactional
    /** The game did not happen: tell the player their in-app payment is on its way back. */
    public void notifyRefunded(Long sessionId, Long participantId, int amountCents) {
        try {
            Session session = sessions.findById(sessionId).orElse(null);
            SessionParticipant p = participantId == null ? null : participants.findById(participantId).orElse(null);
            if (session == null || p == null || p.getProfile() == null) return;
            notify(p.getProfile(), session, "Pagamento devolvido",
                    "O jogo de " + sport(session) + " não se realizou. Os teus "
                            + amountLabel(java.math.BigDecimal.valueOf(amountCents, 2))
                            + " vão ser devolvidos automaticamente (podem demorar 5 a 10 dias a aparecer).");
        } catch (RuntimeException ignored) { /* the refund itself already happened */ }
    }

    /** The player completed a block of games paid in the app: their next in-app game is on Jynlo. */
    public void notifyFreeGameEarned(Profile player, Long sessionId) {
        try {
            Session session = sessions.findById(sessionId).orElse(null);
            if (session == null) return;
            notify(player, session, "O teu próximo jogo é por conta da Jynlo",
                    "Obrigado por jogares com a Jynlo. No próximo jogo com pagamento na app não pagas nada (até 5 €).", null);
        } catch (RuntimeException ignored) { /* best effort */ }
    }

    /** Organiser: a player's place was paid by Jynlo; Jynlo transfers the amount at the end of the month. */
    public void notifyFreeGameUsed(Profile organiser, Profile player, Long sessionId, int cents) {
        try {
            Session session = sessions.findById(sessionId).orElse(null);
            if (session == null || organiser == null) return;
            notify(organiser, session, "Um jogo por conta da Jynlo",
                    "O lugar de @" + player.getUsername() + " no jogo de " + sport(session) + " foi pago pela Jynlo. "
                            + "Transferimos-te " + amountLabel(java.math.BigDecimal.valueOf(cents, 2))
                            + " no fim do mês. Diz-nos onde queres receber em Pagamentos na app.", null);
        } catch (RuntimeException ignored) { /* best effort */ }
    }

    /** Some refunds could not be made automatically: the organiser does them from the payments list. */
    public void notifyRefundsFailed(Long sessionId, int failed) {
        try {
            Session session = sessions.findById(sessionId).orElse(null);
            if (session == null || session.getProfile() == null) return;
            notify(session.getProfile(), session, "Devolução por fazer",
                    (failed == 1 ? "Não foi possível devolver automaticamente 1 pagamento" : "Não foi possível devolver automaticamente " + failed + " pagamentos")
                            + " do jogo de " + sport(session) + ". Devolve-os em Pagamentos, no jogo.");
        } catch (RuntimeException ignored) { /* best effort */ }
    }

    public void notifyIfAllPaid(Long sessionId) {
        try {
            Session session = sessions.findById(sessionId).orElse(null);
            var setup = setups.findById(sessionId).orElse(null);
            if (session == null || setup == null || setup.getAllPaidNotifiedAt() != null
                    || session.getPriceAmount() == null || session.getPriceAmount().signum() <= 0) return;
            List<SessionParticipant> players = active(sessionId).stream()
                    .filter(p -> p.getProfile() != null && !isOrganiser(session, p.getProfile())).toList();
            var guests = approvedGuests(sessionId);
            int total = players.size() + guests.size();
            if (total == 0) return;
            Map<Long, SessionParticipantPayment> rows = payments
                    .findAllById(players.stream().map(SessionParticipant::getId).toList())
                    .stream().collect(Collectors.toMap(SessionParticipantPayment::getParticipantId, Function.identity()));
            boolean everyone = players.stream().allMatch(p -> rows.containsKey(p.getId()) && rows.get(p.getId()).getConfirmedAt() != null)
                    && guests.stream().allMatch(g -> g.getPaidConfirmedAt() != null);
            if (!everyone) return;
            setup.setAllPaidNotifiedAt(Instant.now());
            setups.save(setup);
            String when = session.getGameDate() == null ? "" : " de " + com.example.desporto24.service.SessionReminderService
                    .whenLabel(session.getGameDate().toInstant(), Instant.now()).toLowerCase(java.util.Locale.ROOT);
            notify(session.getProfile(), session, "Todos pagaram 🎉",
                    (total == 1 ? "O jogador do " : "Os " + total + " jogadores do ") + sport(session) + when
                            + (total == 1 ? " já pagou " : " já pagaram ") + amountLabel(session.getPriceAmount()) + ".",
                    com.example.desporto24.enumeration.NotificationType.PAYMENTS_COMPLETE);
        } catch (RuntimeException failed) {
            org.slf4j.LoggerFactory.getLogger(SessionPaymentService.class)
                    .warn("All-paid notification failed for session {}", sessionId, failed);
        }
    }

    /** A game the signed-in player still has to pay, for the «Tens jogos por pagar» card in the feed. */
    /** {@code mbwayPhone}: the number to pay, so the feed card can open MB WAY without the game page (MB WAY only). */
    public record DuePayment(Long sessionId, String sport, Instant gameDate, BigDecimal amount, String method, String mbwayPhone) {}

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<DuePayment> dueFor(String username, Instant now) {
        Profile me = profiles.findUserByUsername(username).orElse(null);
        if (me == null) return List.of();
        List<DuePayment> out = new java.util.ArrayList<>();
        Instant oldest = now.minus(java.time.Duration.ofDays(14));
        // Only games of the last 14 days that have started can be due: ask the database for just those.
        for (SessionParticipant p : participants.findByProfileAndStateWithGameBetween(
                me.getId(), com.example.desporto24.enumeration.ParticipantState.ACTIVE,
                java.util.Date.from(oldest), java.util.Date.from(now))) {
            Session s = p.getSession();
            if (s == null || s.getGameDate() == null || isOrganiser(s, me) || !played(p)) continue;
            if (s.getStatus() == com.example.desporto24.enumeration.SessionStatus.CANCELLED) continue;
            if (s.getPriceAmount() == null || s.getPriceAmount().signum() <= 0) continue;
            Instant start = s.getGameDate().toInstant();
            if (start.isBefore(oldest) || !payOpen(s, now)) continue;
            SessionPaymentSetup setup = setups.findById(s.getId()).orElse(null);
            String method = setup == null ? null : setup.getMethod();
            if (method == null || IN_PERSON.equals(method)) continue;
            var row = payments.findById(p.getId()).orElse(null);
            if (row != null && (row.getClaimedAt() != null || row.getConfirmedAt() != null)) continue;
            out.add(new DuePayment(s.getId(), s.getSport(), start, s.getPriceAmount(), method,
                    MBWAY.equals(method) ? setup.getMbwayPhone() : null));
        }
        out.sort(java.util.Comparator.comparing(DuePayment::gameDate).reversed());
        return out.size() > 5 ? out.subList(0, 5) : out;
    }

    /**
     * Payment opens when the game starts: from then on the people there are the ones who play,
     * so they can pay in the changing room. Before the start, cancellations still change who pays.
     */
    public static final java.time.Duration PAY_AFTER_START = java.time.Duration.ZERO;
    /** "Já podes pagar" goes out an hour after the start, when the game is over, never mid-game. */
    public static final java.time.Duration REMINDER_AFTER_START = java.time.Duration.ofMinutes(60);

    public static Instant payOpensAt(Session session) {
        return session == null || session.getGameDate() == null ? null
                : session.getGameDate().toInstant().plus(PAY_AFTER_START);
    }

    public static boolean payOpen(Session session, Instant now) {
        Instant opens = payOpensAt(session);
        return opens == null || !now.isBefore(opens);
    }

    private void notify(Profile recipient, Session session, String subject, String message) {
        notify(recipient, session, subject, message, com.example.desporto24.enumeration.NotificationType.PAYMENT_REMINDER);
    }

    private void notify(Profile recipient, Session session, String subject, String message,
                        com.example.desporto24.enumeration.NotificationType type) {
        if (notifications == null || recipient == null || recipient.getUsername() == null) return;
        var notification = new com.example.desporto24.register.Notifications.Notifications();
        notification.setUsername(recipient.getUsername());
        notification.setSubject(subject);
        notification.setMessage(message);
        notification.setGreeting("");
        notification.setSignature("");
        notification.setCreatedAt(Instant.now().toString());
        notification.setFriendRequest(false);
        notification.setUpdateProfile(false);
        notification.setSessionInvite(false);
        notification.setNormalMessage(false);
        notification.setToken(null);
        notification.setType(type);
        notification.setSessionId(session.getId());
        notification.setRead(false);
        if (preferences != null && !preferences.allowsInApp(recipient.getUsername(), notification)) return;
        var saved = notifications.save(notification);
        if (pushEvents != null && saved != null && saved.getId() != null) {
            pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                    saved.getUsername(), saved.getId(), NotificationPreferencesService.category(saved),
                    saved.getSessionId(), null, null, true));
        }
    }

    private static String amountLabel(BigDecimal amount) {
        if (amount == null) return "a tua parte";
        return amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " €";
    }

    private static String sport(Session session) {
        String sport = session.getSport();
        return sport == null || sport.isBlank() ? "jogo" : sport.strip();
    }

    private List<com.example.desporto24.model.session.SessionGuestRequest> approvedGuests(Long sessionId) {
        if (guestRequests == null) return List.of();
        return guestRequests.findBySessionIdAndStatusOrderByCreatedAtAsc(sessionId,
                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED);
    }

    /** Only players who played pay: the waiting list is never here, and the organiser's «faltou» removes a player. */
    private List<SessionParticipant> active(Long sessionId) {
        return participants.findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE)
                .stream().filter(SessionPaymentService::played).toList();
    }

    /** Marked as absent (or cancelled too late) by the organiser: did not play, so does not pay. */
    public static boolean played(SessionParticipant p) {
        var a = p == null ? null : p.getAttendanceStatus();
        return a != com.example.desporto24.enumeration.AttendanceStatus.NO_SHOW
                && a != com.example.desporto24.enumeration.AttendanceStatus.LATE_CANCELLED;
    }

    private void save(SessionParticipantPayment row) {
        if (row.getClaimedAt() == null && row.getConfirmedAt() == null) {
            if (payments.existsById(row.getParticipantId())) payments.deleteById(row.getParticipantId());
        } else {
            payments.save(row);
        }
    }

    private static boolean isOrganiser(Session session, Profile profile) {
        return session.getProfile() != null && profile != null
                && session.getProfile().getId() != null && session.getProfile().getId().equals(profile.getId());
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    private static Payee payee(Session session) {
        Profile organiser = session.getProfile();
        if (organiser == null) return null;
        // A private profile keeps its name and photo private: players see the username only.
        if (organiser.isPrivateProfile()) return new Payee(organiser.getUsername(), null, null);
        String name = organiser.getFullName() != null && !organiser.getFullName().isBlank()
                ? organiser.getFullName() : organiser.getNickname();
        return new Payee(organiser.getUsername(), name, organiser.getProfilePicUrl());
    }
}
