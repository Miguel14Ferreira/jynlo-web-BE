package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.CommunityTournament;
import com.example.desporto24.model.community.CommunityTournamentParticipant;
import com.example.desporto24.model.community.CommunityTournamentTeamPlayer;
import com.example.desporto24.model.community.TournamentEntryPayment;
import com.example.desporto24.model.community.TournamentPaymentSetup;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

/**
 * Tournament entry fees, the same way as game payments: the organiser sets the fee and
 * whether players pay by MB WAY to their number or in person; players mark "Já paguei"
 * and an organiser confirms it arrived. Jynlo never holds or moves the money.
 */
@Service
@RequiredArgsConstructor
public class TournamentPaymentService {
    public record Mine(Instant claimedAt, Instant confirmedAt) {}
    public record Player(String username, String fullName, Instant claimedAt, Instant confirmedAt, boolean paidOnline) {}
    /** onlineReady: ONLINE chosen and the receiving organiser's Stripe account can take payments. */
    /** Team tournaments paid in the app: one entry fee per team, paid by its captain. */
    public record Team(Long id, String name, String captain, Instant paidAt, boolean paidOnline) {}
    public record MyTeam(Long id, String name, Instant paidAt) {}
    public record Payments(Integer entryFeeCents, String method, String mbwayPhone, boolean organiser,
                           boolean participant, Mine mine, int confirmedCount, int playerCount, List<Player> players,
                           boolean onlineReady, String onlineAccountUsername,
                           boolean perTeam, List<Team> teams, MyTeam myTeam, String iban, String ibanHolder) {
        public Payments(Integer entryFeeCents, String method, String mbwayPhone, boolean organiser,
                        boolean participant, Mine mine, int confirmedCount, int playerCount, List<Player> players,
                        boolean onlineReady, String onlineAccountUsername,
                        boolean perTeam, List<Team> teams, MyTeam myTeam) {
            this(entryFeeCents, method, mbwayPhone, organiser, participant, mine, confirmedCount, playerCount, players,
                    onlineReady, onlineAccountUsername, perTeam, teams, myTeam, null, null);
        }
    }

    private final CommunityTournamentRepository tournaments;
    private final CommunityMemberRepository members;
    private final CommunityTournamentParticipantRepository participants;
    private final CommunityTournamentTeamPlayerRepository teamPlayers;
    private final TournamentPaymentSetupRepository setups;
    private final TournamentEntryPaymentRepository payments;
    private final ProfileRepository profiles;

    @Autowired(required = false)
    private NotificationsRepository notifications;
    @Autowired(required = false)
    private NotificationPreferencesService preferences;
    @Autowired(required = false)
    private ApplicationEventPublisher pushEvents;
    @Autowired(required = false)
    private com.example.desporto24.service.payment.TournamentOnlinePaymentService online;
    @Autowired(required = false)
    private CommunityTournamentTeamRepository teamRepository;

    private record Access(CommunityTournament tournament, Profile actor, boolean organiser, boolean participant) {}

    @Transactional(readOnly = true)
    public Payments get(Long communityId, Long tournamentId, String username) {
        return view(access(communityId, tournamentId, username));
    }

    /** Organiser: entry fee (cents, null = free) and how to pay. A null method clears the setup. */
    @Transactional
    public Payments setup(Long communityId, Long tournamentId, String username, Integer entryFeeCents, String method, String phone) {
        return setup(communityId, tournamentId, username, entryFeeCents, method, phone, null, null);
    }

    @Transactional
    public Payments setup(Long communityId, Long tournamentId, String username, Integer entryFeeCents, String method,
                          String phone, String iban, String ibanHolder) {
        Access access = access(communityId, tournamentId, username);
        if (!access.organiser()) throw forbidden("Só quem organiza o torneio pode definir a inscrição.");
        if (method == null || method.isBlank()) {
            if (setups.existsById(tournamentId)) setups.deleteById(tournamentId);
            return view(access);
        }
        boolean inApp = SessionPaymentService.ONLINE.equals(method);
        boolean transfer = SessionPaymentService.TRANSFER.equals(method);
        if (!SessionPaymentService.MBWAY.equals(method) && !SessionPaymentService.IN_PERSON.equals(method) && !inApp && !transfer) {
            throw bad("Forma de pagamento inválida");
        }
        if (entryFeeCents != null && (entryFeeCents < 0 || entryFeeCents > 100_000)) {
            throw bad("Indica uma inscrição entre 0 e 1000 €.");
        }
        if (inApp) {
            if (entryFeeCents == null || entryFeeCents < 50) throw bad("Para pagar na app a inscrição tem de ser de pelo menos 0,50 €.");
            if (online == null || !online.canReceive(access.actor().getUsername())) {
                throw conflict("Ativa primeiro os pagamentos na app (Editar perfil → Pagamentos na app). O dinheiro vai para a tua conta Stripe.");
            }
        }
        TournamentPaymentSetup setup = setups.findById(tournamentId).orElseGet(() -> {
            TournamentPaymentSetup fresh = new TournamentPaymentSetup();
            fresh.setTournamentId(tournamentId);
            return fresh;
        });
        setup.setEntryFeeCents(entryFeeCents);
        setup.setMethod(method);
        setup.setMbwayPhone(SessionPaymentService.MBWAY.equals(method)
                ? SessionPaymentService.normalisePhone(phone == null ? "" : phone) : null);
        setup.setOnlineAccountUsername(inApp ? access.actor().getUsername() : null);
        setup.setIban(transfer ? com.example.desporto24.service.payment.Iban.normalise(iban) : null);
        setup.setIbanHolder(transfer ? com.example.desporto24.service.payment.Iban.holder(ibanHolder) : null);
        setup.setUpdatedAt(Instant.now());
        setups.save(setup);
        return view(access);
    }

    /** Player in the tournament: "Já paguei" (or undo it while not confirmed). */
    @Transactional
    public Payments claim(Long communityId, Long tournamentId, String username, boolean paid) {
        Access access = access(communityId, tournamentId, username);
        if (!access.participant()) throw forbidden("Só quem está inscrito no torneio pode marcar a inscrição como paga.");
        var currentSetup = setups.findById(tournamentId).orElse(null);
        if (currentSetup == null) throw conflict("Este torneio não tem inscrição paga.");
        if (SessionPaymentService.ONLINE.equals(currentSetup.getMethod())) throw conflict("Este torneio paga-se na app: usa \"Pagar inscrição\".");
        TournamentEntryPayment row = row(tournamentId, access.actor().getId());
        if (row.getConfirmedAt() != null && !paid) throw conflict("O organizador já confirmou o teu pagamento.");
        row.setClaimedAt(paid ? Instant.now() : null);
        payments.save(row);
        if (paid) notifyOrganisers(access, access.actor().getUsername() + " diz que já pagou a inscrição em \""
                + access.tournament().getName() + "\". Confirma quando receberes.");
        return view(access);
    }

    /** Organiser: confirm (or undo) a player's payment. */
    @Transactional
    public Payments confirm(Long communityId, Long tournamentId, String username, String playerUsername, boolean paid) {
        Access access = access(communityId, tournamentId, username);
        if (!access.organiser()) throw forbidden("Só quem organiza o torneio pode confirmar pagamentos.");
        Profile player = profiles.findUserByUsername(playerUsername == null ? "" : playerUsername)
                .orElseThrow(() -> bad("Jogador não encontrado."));
        if (!isParticipant(tournamentId, player.getId())) throw bad("Este jogador não está inscrito no torneio.");
        TournamentEntryPayment row = row(tournamentId, player.getId());
        row.setConfirmedAt(paid ? Instant.now() : null);
        payments.save(row);
        if (paid) notifyIfAllPaid(tournamentId, access.actor().getId());
        return view(access);
    }

    /**
     * "Todos pagaram": tells the tournament organisers once, when the last player (or, for team tournaments
     * paid in the app, the last team) has paid. excludeProfileId: whoever just did it themselves.
     */
    @Transactional
    public void notifyIfAllPaid(Long tournamentId, Long excludeProfileId) {
        try {
            TournamentPaymentSetup setup = setups.findById(tournamentId).orElse(null);
            CommunityTournament tournament = tournaments.findById(tournamentId).orElse(null);
            if (setup == null || tournament == null || tournament.getCommunity() == null
                    || setup.getAllPaidNotifiedAt() != null || setup.getMethod() == null
                    || setup.getEntryFeeCents() == null || setup.getEntryFeeCents() <= 0) return;
            int total;
            boolean everyone;
            String who;
            if (SessionPaymentService.ONLINE.equals(setup.getMethod()) && perTeam(tournament)) {
                var all = teams(tournamentId);
                total = all.size();
                everyone = all.stream().allMatch(t -> t.getEntryPaidAt() != null);
                who = total == 1 ? "A equipa" : "As " + total + " equipas";
            } else {
                Map<Long, TournamentEntryPayment> byProfile = new HashMap<>();
                for (TournamentEntryPayment p : payments.findByTournamentId(tournamentId)) byProfile.put(p.getProfileId(), p);
                var players = playerProfiles(tournamentId).keySet();
                total = players.size();
                everyone = players.stream().allMatch(id -> byProfile.get(id) != null && byProfile.get(id).getConfirmedAt() != null);
                who = total == 1 ? "O jogador" : "Os " + total + " jogadores";
            }
            if (total == 0 || !everyone) return;
            setup.setAllPaidNotifiedAt(Instant.now());
            setups.save(setup);
            String name = tournament.getName() == null || tournament.getName().isBlank() ? "torneio" : tournament.getName().strip();
            String message = who + " de " + name + (total == 1 ? " já pagou" : " já pagaram") + " a inscrição.";
            Long communityId = tournament.getCommunity().getId();
            if (notifications == null) return;
            for (var m : members.findByCommunityIdOrderByJoinedAtAsc(communityId)) {
                if (m.getRole() != CommunityRole.OWNER && m.getRole() != CommunityRole.ADMIN) continue;
                if (m.getProfile() == null || m.getProfile().getUsername() == null) continue;
                if (excludeProfileId != null && m.getProfile().getId().equals(excludeProfileId)) continue;
                Notifications n = new Notifications();
                n.setUsername(m.getProfile().getUsername());
                n.setSubject("Todos pagaram 🎉");
                n.setMessage(message);
                n.setGreeting("");
                n.setSignature("");
                n.setCreatedAt(Instant.now().toString());
                n.setNormalMessage(true);
                n.setType(NotificationType.PAYMENTS_COMPLETE);
                n.setCommunityId(communityId);
                n.setCompetitionTournamentId(tournamentId);
                n.setRead(false);
                if (preferences != null && !preferences.allowsInApp(n.getUsername(), n)) continue;
                Notifications saved = notifications.save(n);
                if (pushEvents != null && saved != null && saved.getId() != null) {
                    pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                            saved.getUsername(), saved.getId(), NotificationType.PAYMENTS_COMPLETE.name(), null, null, null, true));
                }
            }
        } catch (RuntimeException failed) {
            org.slf4j.LoggerFactory.getLogger(TournamentPaymentService.class)
                    .warn("All-paid notification failed for tournament {}", tournamentId, failed);
        }
    }

    private Payments view(Access access) {
        Long tournamentId = access.tournament().getId();
        Optional<TournamentPaymentSetup> setup = setups.findById(tournamentId);
        Map<Long, TournamentEntryPayment> byProfile = new HashMap<>();
        for (TournamentEntryPayment p : payments.findByTournamentId(tournamentId)) byProfile.put(p.getProfileId(), p);
        boolean inApp = setup.map(x -> SessionPaymentService.ONLINE.equals(x.getMethod())).orElse(false);
        Set<Long> paidOnline = inApp && online != null && access.organiser() ? online.paidOnline(tournamentId) : Set.of();
        LinkedHashMap<Long, Profile> players = playerProfiles(tournamentId);
        int confirmed = 0;
        List<Player> list = new ArrayList<>();
        for (Profile p : players.values()) {
            TournamentEntryPayment pay = byProfile.get(p.getId());
            if (pay != null && pay.getConfirmedAt() != null) confirmed++;
            if (access.organiser()) {
                list.add(new Player(p.getUsername(), p.getFullName(),
                        pay == null ? null : pay.getClaimedAt(), pay == null ? null : pay.getConfirmedAt(),
                        paidOnline.contains(p.getId())));
            }
        }
        TournamentEntryPayment minePay = byProfile.get(access.actor().getId());
        Mine mine = access.participant() ? new Mine(minePay == null ? null : minePay.getClaimedAt(),
                minePay == null ? null : minePay.getConfirmedAt()) : null;
        boolean seesPhone = access.organiser() || access.participant();
        Payments result = new Payments(setup.map(TournamentPaymentSetup::getEntryFeeCents).orElse(null),
                setup.map(TournamentPaymentSetup::getMethod).orElse(null),
                seesPhone ? setup.map(TournamentPaymentSetup::getMbwayPhone).orElse(null) : null,
                access.organiser(), access.participant(), mine, confirmed, players.size(), list,
                inApp && online != null && online.canReceive(setup.get().getOnlineAccountUsername()),
                access.organiser() && inApp ? setup.get().getOnlineAccountUsername() : null,
                false, List.of(), null,
                seesPhone ? setup.map(TournamentPaymentSetup::getIban).orElse(null) : null,
                seesPhone ? setup.map(TournamentPaymentSetup::getIbanHolder).orElse(null) : null);
        if (inApp && perTeam(access.tournament())) {
            // One fee per team: count and list teams instead of players.
            List<com.example.desporto24.model.community.CommunityTournamentTeam> all = teams(tournamentId);
            Set<Long> paidTeams = online != null && access.organiser() ? online.teamsPaidOnline(tournamentId) : Set.of();
            List<Team> teamList = new ArrayList<>();
            MyTeam myTeam = null;
            int paidCount = 0;
            for (var t : all) {
                if (t.getEntryPaidAt() != null) paidCount++;
                String captain = t.getAdminProfile() == null ? null : t.getAdminProfile().getUsername();
                if (access.organiser()) teamList.add(new Team(t.getId(), t.getName(), captain, t.getEntryPaidAt(), paidTeams.contains(t.getId())));
                if (t.getAdminProfile() != null && t.getAdminProfile().getId().equals(access.actor().getId())) {
                    myTeam = new MyTeam(t.getId(), t.getName(), t.getEntryPaidAt());
                }
            }
            return new Payments(result.entryFeeCents(), result.method(), result.mbwayPhone(), result.organiser(),
                    result.participant(), result.mine(), paidCount, all.size(), result.players(),
                    result.onlineReady(), result.onlineAccountUsername(), true, teamList, myTeam,
                    result.iban(), result.ibanHolder());
        }
        return result;
    }

    private static boolean perTeam(CommunityTournament t) {
        return t.getEntryType() == com.example.desporto24.enumeration.TournamentEntryType.TEAM;
    }

    private List<com.example.desporto24.model.community.CommunityTournamentTeam> teams(Long tournamentId) {
        return teamRepository == null ? List.of() : teamRepository.findByTournamentIdOrderByIdAsc(tournamentId);
    }

    /** Team tournaments paid in the app: no calendar until every team has paid. */
    @Transactional(readOnly = true)
    public void requireTeamsPaid(Long tournamentId) {
        var setup = setups.findById(tournamentId).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) return;
        List<String> unpaid = teams(tournamentId).stream().filter(t -> t.getEntryPaidAt() == null)
                .map(com.example.desporto24.model.community.CommunityTournamentTeam::getName).toList();
        if (!unpaid.isEmpty()) {
            throw conflict("Ainda falta pagar a inscrição: " + String.join(", ", unpaid)
                    + ". Só as equipas pagas ficam inscritas: espera pelo pagamento ou remove-as.");
        }
    }

    /** Individual tournaments paid in the app: a sign-up is only confirmed once paid. */
    @Transactional(readOnly = true)
    public void requirePaidBeforeConfirm(Long tournamentId, Long profileId) {
        var setup = setups.findById(tournamentId).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) return;
        boolean paid = payments.findByTournamentIdAndProfileId(tournamentId, profileId)
                .map(TournamentEntryPayment::getConfirmedAt).orElse(null) != null;
        if (!paid) throw conflict("Este jogador ainda não pagou a inscrição. A inscrição fica confirmada sozinha quando pagar.");
    }

    /** Player in the tournament: Stripe's payment page for their entry fee (MB WAY or card). */
    @Transactional
    public com.example.desporto24.service.payment.OnlinePaymentService.Link checkout(
            Long communityId, Long tournamentId, String username) {
        Access access = access(communityId, tournamentId, username);
        if (!access.participant() && !perTeam(access.tournament())) throw forbidden("Só quem está inscrito no torneio pode pagar a inscrição.");
        TournamentPaymentSetup setup = setups.findById(tournamentId).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod()) || online == null) {
            throw conflict("Este torneio não recebe pagamentos na app.");
        }
        Integer cents = setup.getEntryFeeCents();
        if (cents == null || cents < 50) throw conflict("Este torneio não tem inscrição definida.");
        if (perTeam(access.tournament())) {
            var team = teams(tournamentId).stream()
                    .filter(t -> t.getAdminProfile() != null && t.getAdminProfile().getId().equals(access.actor().getId()))
                    .findFirst().orElseThrow(() -> forbidden("Só o capitão da equipa paga a inscrição da equipa."));
            if (team.getEntryPaidAt() != null) throw conflict("A inscrição da tua equipa já está paga.");
            return online.checkout(communityId, tournamentId, access.tournament().getName(), access.actor().getId(),
                    team.getId(), cents, setup.getOnlineAccountUsername());
        }
        TournamentEntryPayment mine = payments.findByTournamentIdAndProfileId(tournamentId, access.actor().getId()).orElse(null);
        if (mine != null && mine.getConfirmedAt() != null) throw conflict("Já pagaste a inscrição.");
        return online.checkout(communityId, tournamentId, access.tournament().getName(), access.actor().getId(),
                cents, setup.getOnlineAccountUsername());
    }

    /** Organiser: gives back a player's in-app entry fee (Stripe's fee is not returned). */
    @Transactional
    public Payments refund(Long communityId, Long tournamentId, String username, String playerUsername) {
        Access access = access(communityId, tournamentId, username);
        if (!access.organiser()) throw forbidden("Só quem organiza o torneio pode devolver pagamentos.");
        if (online == null) throw conflict("Os pagamentos na app não estão ativos.");
        Profile player = profiles.findUserByUsername(playerUsername == null ? "" : playerUsername)
                .orElseThrow(() -> bad("Jogador não encontrado."));
        online.refundPlayer(tournamentId, player.getId());
        return view(access);
    }

    /** Organiser: gives back a team's in-app entry fee. */
    @Transactional
    public Payments refundTeam(Long communityId, Long tournamentId, String username, Long teamId) {
        Access access = access(communityId, tournamentId, username);
        if (!access.organiser()) throw forbidden("Só quem organiza o torneio pode devolver pagamentos.");
        if (online == null || teamId == null) throw conflict("Os pagamentos na app não estão ativos.");
        online.refundTeam(tournamentId, teamId);
        return view(access);
    }

    /** Individual participants and team players, each person once. */
    private LinkedHashMap<Long, Profile> playerProfiles(Long tournamentId) {
        LinkedHashMap<Long, Profile> result = new LinkedHashMap<>();
        for (CommunityTournamentParticipant p : participants.findByTournamentIdOrderByIdAsc(tournamentId)) {
            if (p.getProfile() != null) result.putIfAbsent(p.getProfile().getId(), p.getProfile());
        }
        for (CommunityTournamentTeamPlayer p : teamPlayers.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId)) {
            if (p.getProfile() != null) result.putIfAbsent(p.getProfile().getId(), p.getProfile());
        }
        return result;
    }

    private boolean isParticipant(Long tournamentId, Long profileId) {
        return participants.existsByTournamentIdAndProfileId(tournamentId, profileId)
                || teamPlayers.existsByTournamentIdAndProfileId(tournamentId, profileId);
    }

    private TournamentEntryPayment row(Long tournamentId, Long profileId) {
        return payments.findByTournamentIdAndProfileId(tournamentId, profileId).orElseGet(() -> {
            TournamentEntryPayment fresh = new TournamentEntryPayment();
            fresh.setTournamentId(tournamentId);
            fresh.setProfileId(profileId);
            return fresh;
        });
    }

    private Access access(Long communityId, Long tournamentId, String username) {
        Profile actor = profiles.findUserByUsername(username == null ? "" : username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida"));
        CommunityTournament tournament = tournaments.findById(tournamentId)
                .filter(t -> t.getCommunity() != null && Objects.equals(t.getCommunity().getId(), communityId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Torneio não encontrado"));
        var membership = members.findByCommunityIdAndProfileId(communityId, actor.getId()).orElse(null);
        if (membership == null) throw forbidden("Não pertences a esta comunidade");
        boolean organiser = membership.getRole() == CommunityRole.OWNER || membership.getRole() == CommunityRole.ADMIN;
        return new Access(tournament, actor, organiser, isParticipant(tournamentId, actor.getId()));
    }

    private void notifyOrganisers(Access access, String message) {
        if (notifications == null) return;
        Long communityId = access.tournament().getCommunity().getId();
        for (var m : members.findByCommunityIdOrderByJoinedAtAsc(communityId)) {
            if (m.getRole() != CommunityRole.OWNER && m.getRole() != CommunityRole.ADMIN) continue;
            if (m.getProfile() == null || m.getProfile().getUsername() == null) continue;
            if (m.getProfile().getId().equals(access.actor().getId())) continue;
            Notifications n = new Notifications();
            n.setUsername(m.getProfile().getUsername());
            n.setSubject("Inscrição paga");
            n.setMessage(message);
            n.setGreeting("");
            n.setSignature("");
            n.setCreatedAt(Instant.now().toString());
            n.setNormalMessage(true);
            n.setType(NotificationType.TOURNAMENT_RESULT);
            n.setCommunityId(communityId);
            n.setCompetitionTournamentId(access.tournament().getId());
            n.setRead(false);
            if (preferences != null && !preferences.allowsInApp(n.getUsername(), n)) continue;
            Notifications saved = notifications.save(n);
            if (pushEvents != null && saved != null && saved.getId() != null) {
                pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                        saved.getUsername(), saved.getId(), NotificationType.TOURNAMENT_RESULT.name(), null, null, null, true));
            }
        }
    }

    private static ResponseStatusException forbidden(String message) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, message);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
