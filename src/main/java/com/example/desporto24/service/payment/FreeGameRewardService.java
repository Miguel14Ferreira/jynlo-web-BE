package com.example.desporto24.service.payment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * «Jogo por conta da Jynlo»: every {@code every} games played and paid in the app, the next in-app game is free for
 * the player (up to {@code maxCents}). The organiser still counts the place as paid; Miguel reimburses organisers
 * each month from the admin list. Rules against abuse: only games paid in the app, with at least
 * {@link #MIN_PLAYERS} players, organised by someone else, by accounts at least 30 days old that are not store robots;
 * at most one free game per person per month and a total monthly budget.
 */
@Service
public class FreeGameRewardService {
    static final int MIN_PLAYERS = 6;
    static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");

    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final int every;
    private final int maxCents;
    private final int monthlyCapCents;

    public FreeGameRewardService(JdbcTemplate jdbc,
                                 @Value("${jynlo.rewards.enabled:true}") boolean enabled,
                                 @Value("${jynlo.rewards.every:10}") int every,
                                 @Value("${jynlo.rewards.max-cents:500}") int maxCents,
                                 @Value("${jynlo.rewards.monthly-cap-cents:5000}") int monthlyCapCents) {
        this.jdbc = jdbc;
        this.enabled = enabled;
        this.every = every;
        this.maxCents = maxCents;
        this.monthlyCapCents = monthlyCapCents;
    }

    /** What the player sees: «7 de 10 jogos para o próximo jogo por conta da Jynlo». */
    public record Progress(boolean enabled, int counted, int every, int towardsNext, boolean available,
                           int maxCents, String blockedReason) {}

    public Progress progress(String username) {
        Long id = profileId(username);
        if (!enabled || id == null) return new Progress(false, 0, every, 0, false, maxCents, null);
        int counted = countedGames(id);
        int used = usedRewards(id);
        boolean earned = counted / every > used;
        int towards = earned ? every : counted - used * every;
        if (towards < 0) towards = 0;
        String blocked = earned ? blockedReason(id) : null;
        return new Progress(true, counted, every, Math.min(towards, every), earned && blocked == null, maxCents, blocked);
    }

    /**
     * Called before a Stripe checkout: when the player has a free game and the price fits, records it and marks the
     * place paid. Returns true when nothing is left to pay.
     */
    @Transactional
    public boolean coverIfAvailable(long profileId, long sessionId, long participantId, Long organiserId, int cents) {
        if (!enabled || cents <= 0 || cents > maxCents) return false;
        // One at a time per player, so two taps cannot use the same reward twice.
        jdbc.queryForList("select id from desporto24.profile where id = ? for update", profileId);
        if (counted(profileId) / every <= usedRewards(profileId)) return false;
        if (blockedReason(profileId) != null) return false;
        if (monthTotalCents() + cents > monthlyCapCents) return false;
        jdbc.update("insert into desporto24.free_game_reward (profile_id, session_id, participant_id, organiser_profile_id, amount_cents)"
                + " values (?, ?, ?, ?, ?) on conflict (participant_id) do nothing",
                profileId, sessionId, participantId, organiserId, cents);
        jdbc.update("insert into desporto24.session_participant_payment (participant_id, claimed_at, confirmed_at)"
                + " values (?, now(), now()) on conflict (participant_id) do update"
                + " set claimed_at = coalesce(session_participant_payment.claimed_at, now()),"
                + " confirmed_at = coalesce(session_participant_payment.confirmed_at, now())", participantId);
        return true;
    }

    /** True when the game just paid completes a block of {@code every}: the player has earned a free game. */
    public boolean justEarned(long profileId) {
        if (!enabled) return false;
        int counted = counted(profileId);
        return counted > 0 && counted % every == 0;
    }

    private int counted(long profileId) { return countedGames(profileId); }

    int countedGames(long profileId) {
        Integer n = jdbc.queryForObject("""
                select count(distinct sp.session_id) from desporto24.session_participant sp
                  join desporto24.session s on s.id = sp.session_id
                  join desporto24.session_online_payment op on op.participant_id = sp.id and op.status = 'PAID'
                 where sp.profile_id = ?
                   and sp.state = 'ACTIVE'
                   and sp.attendance_status not in ('NO_SHOW', 'LATE_CANCELLED')
                   and s.perfil_id <> sp.profile_id
                   and (select count(*) from desporto24.session_participant o
                         where o.session_id = s.id and o.state = 'ACTIVE') >= ?
                """, Integer.class, profileId, MIN_PLAYERS);
        return n == null ? 0 : n;
    }

    int usedRewards(long profileId) {
        Integer n = jdbc.queryForObject("select count(*) from desporto24.free_game_reward where profile_id = ?",
                Integer.class, profileId);
        return n == null ? 0 : n;
    }

    /** Why an earned game cannot be used right now, in words for the player; null when it can. */
    String blockedReason(long profileId) {
        Map<String, Object> p = jdbc.queryForMap(
                "select join_date, review_account from desporto24.profile where id = ?", profileId);
        if (Boolean.TRUE.equals(p.get("review_account"))) return "Indisponível para esta conta.";
        Object joined = p.get("join_date");
        if (joined instanceof java.util.Date d && d.toInstant().isAfter(Instant.now().minus(java.time.Duration.ofDays(30)))) {
            return "Disponível quando a tua conta tiver 30 dias.";
        }
        Timestamp start = monthStart();
        Integer thisMonth = jdbc.queryForObject("select count(*) from desporto24.free_game_reward where profile_id = ? and created_at >= ?",
                Integer.class, profileId, start);
        if (thisMonth != null && thisMonth > 0) return "Já usaste um jogo por conta da Jynlo este mês. Fica para o próximo.";
        if (monthTotalCents() + 1 > monthlyCapCents) return "Os jogos por conta da Jynlo deste mês esgotaram. Fica para o próximo.";
        return null;
    }

    int monthTotalCents() {
        Integer n = jdbc.queryForObject("select coalesce(sum(amount_cents), 0) from desporto24.free_game_reward where created_at >= ?",
                Integer.class, monthStart());
        return n == null ? 0 : n;
    }

    private static Timestamp monthStart() {
        return Timestamp.from(YearMonth.now(LISBON).atDay(1).atStartOfDay(LISBON).toInstant());
    }

    private Long profileId(String username) {
        List<Long> ids = jdbc.queryForList("select id from desporto24.profile where lower(username) = lower(?)", Long.class, username);
        return ids.isEmpty() ? null : ids.get(0);
    }

    // ---------- Admin: who to reimburse ----------

    public record Item(long id, long sessionId, String player, int amountCents, Instant createdAt, Instant reimbursedAt) {}
    public record OrganiserDue(String organiser, String fullName, String email, int games, int totalCents,
                               int pendingCents, List<Item> items, PayoutDetails payout) {}
    public record Month(String month, int totalCents, int pendingCents, int capCents, List<OrganiserDue> organisers) {}

    public Month month(YearMonth month) {
        Timestamp from = Timestamp.from(month.atDay(1).atStartOfDay(LISBON).toInstant());
        Timestamp to = Timestamp.from(month.plusMonths(1).atDay(1).atStartOfDay(LISBON).toInstant());
        List<Map<String, Object>> rows = jdbc.queryForList("""
                select r.id, r.session_id, r.amount_cents, r.created_at, r.reimbursed_at,
                       pl.username as player, o.username as organiser, o.full_name, o.email
                  from desporto24.free_game_reward r
                  join desporto24.profile pl on pl.id = r.profile_id
                  left join desporto24.profile o on o.id = r.organiser_profile_id
                 where r.created_at >= ? and r.created_at < ?
                 order by o.username, r.created_at
                """, from, to);
        Map<String, List<Map<String, Object>>> byOrganiser = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            byOrganiser.computeIfAbsent(String.valueOf(row.get("organiser")), k -> new ArrayList<>()).add(row);
        }
        List<OrganiserDue> organisers = new ArrayList<>();
        int total = 0, pending = 0;
        for (var entry : byOrganiser.entrySet()) {
            List<Item> items = new ArrayList<>();
            int sum = 0, open = 0;
            for (Map<String, Object> r : entry.getValue()) {
                int cents = ((Number) r.get("amount_cents")).intValue();
                Instant reimbursed = r.get("reimbursed_at") == null ? null : ((Timestamp) r.get("reimbursed_at")).toInstant();
                items.add(new Item(((Number) r.get("id")).longValue(), ((Number) r.get("session_id")).longValue(),
                        (String) r.get("player"), cents, ((Timestamp) r.get("created_at")).toInstant(), reimbursed));
                sum += cents;
                if (reimbursed == null) open += cents;
            }
            Map<String, Object> first = entry.getValue().get(0);
            organisers.add(new OrganiserDue(entry.getKey(), (String) first.get("full_name"), (String) first.get("email"),
                    items.size(), sum, open, items, payoutOf(entry.getKey())));
            total += sum;
            pending += open;
        }
        return new Month(month.toString(), total, pending, monthlyCapCents, organisers);
    }

    /** Miguel paid this organiser: every open item of that month is marked reimbursed. */
    @Transactional
    public int markReimbursed(String organiser, YearMonth month) {
        Timestamp from = Timestamp.from(month.atDay(1).atStartOfDay(LISBON).toInstant());
        Timestamp to = Timestamp.from(month.plusMonths(1).atDay(1).atStartOfDay(LISBON).toInstant());
        return jdbc.update("""
                update desporto24.free_game_reward set reimbursed_at = now()
                 where reimbursed_at is null and created_at >= ? and created_at < ?
                   and organiser_profile_id = (select id from desporto24.profile where lower(username) = lower(?))
                """, from, to, organiser);
    }

    static LocalDate today() { return LocalDate.now(LISBON); }

    // ---------- Where the organiser receives the reimbursement ----------

    public record PayoutDetails(String method, String mbwayPhone, String iban, String ibanHolder) {}
    public record PayoutRequest(String method, String mbwayPhone, String iban, String ibanHolder) {}

    /** The organiser's own details, plus what Jynlo still owes them. */
    public record MyPayout(PayoutDetails details, int owedCents) {}

    public MyPayout myPayout(String username) {
        Long id = profileId(username);
        if (id == null) return new MyPayout(null, 0);
        Integer owed = jdbc.queryForObject("select coalesce(sum(amount_cents), 0) from desporto24.free_game_reward"
                + " where organiser_profile_id = ? and reimbursed_at is null", Integer.class, id);
        return new MyPayout(payoutOf(id), owed == null ? 0 : owed);
    }

    @Transactional
    public MyPayout savePayout(String username, PayoutRequest request) {
        Long id = profileId(username);
        if (id == null || request == null) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST, "Pedido inválido");
        String phone = null, iban = null, holder = null;
        if ("MBWAY".equals(request.method())) {
            phone = com.example.desporto24.service.SessionPaymentService.normalisePhone(request.mbwayPhone() == null ? "" : request.mbwayPhone());
        } else if ("TRANSFER".equals(request.method())) {
            iban = Iban.normalise(request.iban());
            holder = Iban.holder(request.ibanHolder());
        } else {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Escolhe MB WAY ou transferência");
        }
        jdbc.update("""
                insert into desporto24.organiser_payout_details (profile_id, mbway_phone, iban, iban_holder, updated_at)
                values (?, ?, ?, ?, now())
                on conflict (profile_id) do update set mbway_phone = excluded.mbway_phone, iban = excluded.iban,
                  iban_holder = excluded.iban_holder, updated_at = now()
                """, id, phone, iban, holder);
        return myPayout(username);
    }

    private PayoutDetails payoutOf(String username) {
        Long id = profileId(username);
        return id == null ? null : payoutOf(id);
    }

    private PayoutDetails payoutOf(long profileId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select mbway_phone, iban, iban_holder from desporto24.organiser_payout_details where profile_id = ?", profileId);
        if (rows.isEmpty()) return null;
        Map<String, Object> r = rows.get(0);
        String phone = (String) r.get("mbway_phone");
        return new PayoutDetails(phone != null ? "MBWAY" : "TRANSFER", phone, (String) r.get("iban"), (String) r.get("iban_holder"));
    }
}
