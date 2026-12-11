package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionCourtBooking;
import com.example.desporto24.model.venue.*;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionCourtBookingRepository;
import com.example.desporto24.repository.venue.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Jynlo court bookings, first version: the person responsible for a venue claims it
 * (an admin approves), lists courts and opening hours, and confirms or declines the
 * requests players send for free slots. Payment happens at the venue for now.
 */
@Service
@RequiredArgsConstructor
public class VenueBookingService {
    static final ZoneId ZONE = ZoneId.of("Europe/Lisbon");
    static final int MAX_COURTS = 30;
    static final int MAX_RANGES_PER_DAY = 3;
    static final int MAX_PENDING_CLAIMS = 5;
    static final int MAX_PENDING_REQUESTS = 5;
    static final int BOOKING_WINDOW_DAYS = 60;
    static final Duration MIN_NOTICE = Duration.ofMinutes(30);
    /** Automatic payment: how long a request holds its slot while the player pays (Stripe's payment page lasts 30+ min). */
    static final Duration PAY_HOLD = Duration.ofMinutes(30);
    static final List<VenueBookingRequest.Status> HOLDING =
            List.of(VenueBookingRequest.Status.PENDING, VenueBookingRequest.Status.CONFIRMED);
    private static final Pattern TIME = Pattern.compile("^([01]\\d|2[0-3]):([0-5]\\d)$");
    private static final Pattern PHONE = Pattern.compile("^[+0-9 ()-]{6,40}$");

    private final VenueRepository venues;
    private final VenueOwnershipClaimRepository claims;
    private final VenueManagerRepository managers;
    private final VenueCourtRepository courts;
    private final VenueOpeningHoursRepository hours;
    private final VenueBookingRequestRepository bookings;
    private final VenuePaymentSetupRepository paymentSetups;
    private final ProfileRepository profiles;
    private final SessionRepository sessions;
    private final SessionCourtBookingRepository sessionCourtBookings;
    private final NotificationsRepository notifications;
    private final NotificationPreferencesService preferences;
    private final ApplicationEventPublisher events;
    private final VenuePlayerBlockRepository blocks;
    private final com.example.desporto24.service.payment.VenueOnlinePaymentService onlinePayments;
    /** Optional so older wiring and tests keep working; absent means no venue is ever paused. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.venue.VenueBookingPauseRepository pauses;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.venue.VenueCancellationPolicyRepository policies;
    /** Optional for the same reason: proof that a venue's first manager really belongs to it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private VenueClaimVerificationService verification;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.company.CompanyMemberRepository companyMembers;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.company.CompanyVenueRepository companyVenues;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.company.CompanyRepository companyRepository;
    static final Set<String> ROLE_TYPES = Set.of("OWNER", "MANAGER", "STAFF");

    // ---- Views -------------------------------------------------------------------------

    /** adminSetup: a Jynlo administrator who is not a manager may still set up courts, hours and payment for the venue. */
    /** paused: the venue stopped taking new bookings for now; upcomingConfirmed: confirmed bookings still to come (managers only). */
    public record ManagementStatus(boolean manager, String claimStatus, String decisionNote, boolean acceptsBookings,
                                   boolean adminSetup, boolean paused, int upcomingConfirmed, Long companyId) {
        public ManagementStatus(boolean manager, String claimStatus, String decisionNote, boolean acceptsBookings,
                                boolean adminSetup) {
            this(manager, claimStatus, decisionNote, acceptsBookings, adminSetup, false, 0, null);
        }
        public ManagementStatus(boolean manager, String claimStatus, String decisionNote, boolean acceptsBookings,
                                boolean adminSetup, boolean paused, int upcomingConfirmed) {
            this(manager, claimStatus, decisionNote, acceptsBookings, adminSetup, paused, upcomingConfirmed, null);
        }
    }
    public record ClaimView(Long id, Long venueId, String venueName, String venueCity, String username,
                            String roleDescription, String contactPhone, String status, Instant createdAt,
                            Instant decidedAt, String decidedBy, String decisionNote, Long companyId, String companyName) {
        public ClaimView(Long id, Long venueId, String venueName, String venueCity, String username,
                         String roleDescription, String contactPhone, String status, Instant createdAt,
                         Instant decidedAt, String decidedBy, String decisionNote) {
            this(id, venueId, venueName, venueCity, username, roleDescription, contactPhone, status, createdAt,
                    decidedAt, decidedBy, decisionNote, null, null);
        }
    }
    /** Published when an approved claim named a company: the company adds the venue (no circular wiring). */
    public record ClaimApprovedForCompany(Long companyId, Long venueId, String username) {}
    public record CourtView(Long id, String name, String sport, Integer priceCents, int slotMinutes, boolean active) {}
    public record HoursView(int dayOfWeek, String openTime, String closeTime) {}
    /** paymentMethod: MBWAY, IN_PERSON or ONLINE (null = not set, pay at the venue); mbwayPhone only for its managers. */
    /** managed: someone already runs this venue on Jynlo (no «gere este recinto?» invitation then). */
    public record Offer(Long venueId, boolean acceptsBookings, List<CourtView> courts, List<HoursView> hours,
                        String paymentMethod, String mbwayPhone, Integer cancelHours, String refundMode, boolean managed) {
        public Offer(Long venueId, boolean acceptsBookings, List<CourtView> courts, List<HoursView> hours,
                     String paymentMethod, String mbwayPhone, Integer cancelHours, String refundMode) {
            this(venueId, acceptsBookings, courts, hours, paymentMethod, mbwayPhone, cancelHours, refundMode, acceptsBookings);
        }
        public Offer(Long venueId, boolean acceptsBookings, List<CourtView> courts, List<HoursView> hours,
                     String paymentMethod, String mbwayPhone) {
            this(venueId, acceptsBookings, courts, hours, paymentMethod, mbwayPhone, 0, VenueCancellationPolicy.MANUAL);
        }
    }
    public record CancellationInput(Integer cancelHours, String refundMode) {}
    static final Set<Integer> CANCEL_HOURS = Set.of(0, 2, 6, 12, 24, 48);
    public record Slot(Instant start, Instant end, boolean free) {}
    public record CourtSlots(Long courtId, String name, String sport, Integer priceCents, int slotMinutes, List<Slot> slots) {}
    public record DaySlots(Long venueId, String date, List<CourtSlots> courts) {}
    public record BookingView(Long id, Long venueId, String venueName, Long courtId, String courtName,
                              String requesterUsername, Instant startAt, Instant endAt, String status,
                              Integer priceCents, String playerNote, String ownerNote, Long sessionId,
                              Instant createdAt, Instant decidedAt, String paymentMethod, String mbwayPhone,
                              Instant paidClaimedAt, Instant paidConfirmedAt, Instant payBy) {}
    public record VenueAvailability(Long venueId, String name, String city, String district, Double latitude,
                                    Double longitude, String paymentMethod, List<CourtSlots> courts,
                                    Integer cancelHours, String refundMode) {}
    public record BlockView(Long id, String username, String reason, Instant createdAt, String createdBy) {}
    public record ManagedVenue(Long venueId, String name, String city, long pendingRequests, boolean acceptsBookings) {}

    public record CourtInput(Long id, String name, String sport, Integer priceCents, Integer slotMinutes, Boolean active) {}
    public record HoursInput(Integer dayOfWeek, String openTime, String closeTime) {}

    // ---- Claims ------------------------------------------------------------------------

    @Transactional
    public ClaimView claim(Long venueId, String username, String roleDescription, String contactPhone) {
        return claim(venueId, username, roleDescription, contactPhone, null, null, null);
    }

    /** fullName, roleType and certidaoCode come from newer apps; older ones send only the first two fields. */
    @Transactional
    public ClaimView claim(Long venueId, String username, String roleDescription, String contactPhone,
                           String fullName, String roleType, String certidaoCode) {
        return claim(venueId, username, roleDescription, contactPhone, fullName, roleType, certidaoCode, null);
    }

    /** companyId: optional, one of the person's companies; the venue joins it once the claim is approved. */
    @Transactional
    public ClaimView claim(Long venueId, String username, String roleDescription, String contactPhone,
                           String fullName, String roleType, String certidaoCode, Long companyId) {
        Venue venue = venue(venueId);
        if (companyId != null) {
            if (companyMembers == null || companyMembers.findByCompanyIdAndUsernameIgnoreCase(companyId, username).isEmpty()) {
                throw bad("Só podes pedir em nome de uma empresa de que fazes parte.");
            }
            if (companyVenues != null && companyVenues.findByVenueId(venueId).isPresent()) {
                throw bad("Este recinto já pertence a uma empresa na Jynlo.");
            }
        }
        if (managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) {
            throw conflict("Já geres este recinto.");
        }
        Optional<VenueOwnershipClaim> pending = claims.findFirstByVenueIdAndUsernameIgnoreCaseAndStatus(
                venueId, username, VenueOwnershipClaim.Status.PENDING);
        if (pending.isPresent()) return claimView(pending.get(), venue);
        if (claims.countByUsernameIgnoreCaseAndStatus(username, VenueOwnershipClaim.Status.PENDING) >= MAX_PENDING_CLAIMS) {
            throw bad("Já tens vários pedidos à espera de aprovação. Aguarda a resposta antes de enviar mais.");
        }
        String role = roleDescription == null ? "" : roleDescription.strip();
        if (role.length() < 10 || role.length() > 300) {
            throw bad("Explica em 10 a 300 caracteres qual é a tua ligação a este recinto.");
        }
        String phone = contactPhone == null || contactPhone.isBlank() ? null : contactPhone.strip();
        if (phone != null && !PHONE.matcher(phone).matches()) throw bad("Indica um telefone válido.");
        VenueOwnershipClaim claim = new VenueOwnershipClaim();
        claim.setVenueId(venueId);
        claim.setUsername(username);
        claim.setRoleDescription(role);
        claim.setContactPhone(phone);
        claim.setStatus(VenueOwnershipClaim.Status.PENDING);
        claim.setCreatedAt(Instant.now());
        String name = fullName == null ? null : fullName.strip();
        if (name != null && !name.isEmpty()) {
            if (name.length() < 3 || name.length() > 120) throw bad("Indica o teu nome completo.");
            claim.setFullName(name);
        }
        String type = roleType == null ? null : roleType.strip().toUpperCase(java.util.Locale.ROOT);
        if (type != null && !type.isEmpty()) {
            if (!ROLE_TYPES.contains(type)) throw bad("Escolhe se és dono, gerente ou funcionário.");
            claim.setRoleType(type);
        }
        String certidao = certidaoCode == null ? null : certidaoCode.strip();
        if (certidao != null && !certidao.isEmpty()) {
            if (!certidao.matches("[0-9A-Za-z-]{8,40}")) throw bad("O código da certidão permanente não parece válido.");
            claim.setCertidaoCode(certidao);
        }
        claim.setCompanyId(companyId);
        VenueOwnershipClaim stored = claims.save(claim);
        ClaimView saved = claimView(stored, venue);
        // Only a venue's first manager is checked by Jynlo: the code goes to the venue's public contact.
        if (verification != null && managers.findByVenueId(venueId).isEmpty()) verification.afterClaim(stored, venue);
        // A venue that already has managers decides its own team; Jynlo only approves a venue's first manager.
        for (VenueManager m : managers.findByVenueId(venueId)) {
            notify(m.getUsername(), venueId, "Novo pedido para gerir \"" + venue.getName() + "\"",
                    "@" + username + " diz que faz parte da administração do recinto. Aprova ou recusa em Equipa, na gestão do recinto.");
        }
        return saved;
    }

    // ---- Venue team: its managers approve, add and remove each other -------------------

    public record TeamMember(String username, Instant since) {}
    public record Team(Long venueId, String venueName, List<TeamMember> members, List<ClaimView> pendingClaims) {}

    /** For other venue services (statistics): managers of this venue, or Jynlo admins. */
    public void requireManagerOrAdminAccess(Long venueId, String username) {
        requireManagerOrAdmin(venueId, username);
    }

    private void requireManagerOrAdmin(Long venueId, String username) {
        venue(venueId);
        if (username != null && (managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username) || admin(username))) return;
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem gere o recinto pode fazer isto.");
    }

    @Transactional(readOnly = true)
    public Team team(Long venueId, String username) {
        requireManagerOrAdmin(venueId, username);
        Venue venue = venue(venueId);
        List<TeamMember> members = managers.findByVenueId(venueId).stream()
                .sorted(java.util.Comparator.comparing(VenueManager::getCreatedAt, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder())))
                .map(m -> new TeamMember(m.getUsername(), m.getCreatedAt())).toList();
        List<ClaimView> pending = claims.findByStatusOrderByCreatedAtAsc(VenueOwnershipClaim.Status.PENDING).stream()
                .filter(c -> venueId.equals(c.getVenueId())).map(c -> claimView(c, venue)).toList();
        return new Team(venueId, venue.getName(), members, pending);
    }

    @Transactional
    public Team decideTeamClaim(Long venueId, Long claimId, String username, boolean approve, String note) {
        requireManagerOrAdmin(venueId, username);
        VenueOwnershipClaim claim = claims.findById(claimId)
                .filter(c -> venueId.equals(c.getVenueId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido não encontrado"));
        if (claim.getStatus() != VenueOwnershipClaim.Status.PENDING) throw conflict("Este pedido já foi decidido.");
        decideClaim(claimId, username, approve, note);
        return team(venueId, username);
    }

    @Transactional
    public Team addTeamMember(Long venueId, String username, String target) {
        requireManagerOrAdmin(venueId, username);
        Venue venue = venue(venueId);
        String handle = target == null ? "" : target.strip().replaceFirst("^@", "");
        if (handle.isEmpty()) throw bad("Indica o @utilizador da pessoa.");
        com.example.desporto24.model.Profile person = profiles.findUserByUsernameIgnoreCase(handle)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .orElseThrow(() -> bad("Não encontrámos @" + handle + " na Jynlo. A pessoa tem de criar conta primeiro."));
        String exact = person.getUsername();
        if (managers.existsByVenueIdAndUsernameIgnoreCase(venueId, exact)) throw conflict("@" + exact + " já faz parte da equipa.");
        VenueManager manager = new VenueManager();
        manager.setVenueId(venueId);
        manager.setUsername(exact);
        manager.setCreatedAt(Instant.now());
        managers.save(manager);
        // Their own request, if any, is settled by being added.
        claims.findFirstByVenueIdAndUsernameIgnoreCaseAndStatus(venueId, exact, VenueOwnershipClaim.Status.PENDING)
                .ifPresent(c -> {
                    c.setStatus(VenueOwnershipClaim.Status.APPROVED);
                    c.setDecidedAt(Instant.now());
                    c.setDecidedBy(username);
                    claims.save(c);
                });
        notify(exact, venueId, "Agora fazes parte da equipa de \"" + venue.getName() + "\"",
                "@" + username + " adicionou-te à gestão do recinto: reservas, campos e horários.");
        return team(venueId, username);
    }

    @Transactional
    public Team removeTeamMember(Long venueId, String username, String target) {
        requireManagerOrAdmin(venueId, username);
        Venue venue = venue(venueId);
        List<VenueManager> all = managers.findByVenueId(venueId);
        List<VenueManager> gone = all.stream().filter(m -> m.getUsername().equalsIgnoreCase(target == null ? "" : target.strip())).toList();
        if (gone.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Essa pessoa não faz parte da equipa.");
        if (gone.size() >= all.size()) throw conflict("O recinto tem de ficar com pelo menos uma pessoa na equipa.");
        gone.forEach(managers::delete);
        if (!gone.get(0).getUsername().equalsIgnoreCase(username)) {
            notify(gone.get(0).getUsername(), venueId, "Deixaste a equipa de \"" + venue.getName() + "\"",
                    "@" + username + " retirou-te da gestão do recinto.");
        }
        return team(venueId, username);
    }

    @Transactional(readOnly = true)
    public ManagementStatus status(Long venueId, String username) {
        venue(venueId);
        boolean manager = username != null && managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username);
        Optional<VenueOwnershipClaim> last = username == null ? Optional.empty()
                : claims.findFirstByVenueIdAndUsernameIgnoreCaseOrderByCreatedAtDesc(venueId, username);
        return new ManagementStatus(manager, last.map(c -> c.getStatus().name()).orElse(null),
                last.map(VenueOwnershipClaim::getDecisionNote).orElse(null), accepts(venueId),
                !manager && admin(username), paused(venueId), manager ? upcomingConfirmed(venueId).size() : 0,
                // Managers see whether the venue already belongs to a company (else Jynlo suggests the club profile).
                manager && companyVenues != null ? companyVenues.findByVenueId(venueId).map(cv -> cv.getCompanyId()).orElse(null) : null);
    }

    @Transactional(readOnly = true)
    public List<ClaimView> pendingClaims() {
        // Requests for a venue that already has managers are theirs to decide (Equipa), not Jynlo's.
        return claims.findByStatusOrderByCreatedAtAsc(VenueOwnershipClaim.Status.PENDING).stream()
                .filter(c -> managers.findByVenueId(c.getVenueId()).isEmpty())
                .map(c -> claimView(c, venues.findById(c.getVenueId()).orElse(null))).toList();
    }

    @Transactional(readOnly = true)
    public List<ClaimView> decidedClaims() {
        return claims.findTop50ByStatusNotOrderByDecidedAtDesc(VenueOwnershipClaim.Status.PENDING).stream()
                .map(c -> claimView(c, venues.findById(c.getVenueId()).orElse(null))).toList();
    }

    @Transactional
    public ClaimView decideClaim(Long claimId, String admin, boolean approve, String note) {
        VenueOwnershipClaim claim = claims.findById(claimId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido não encontrado"));
        if (claim.getStatus() != VenueOwnershipClaim.Status.PENDING) throw conflict("Este pedido já foi decidido.");
        String cleanNote = note == null || note.isBlank() ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 500) throw bad("A nota pode ter até 500 caracteres.");
        Venue venue = venue(claim.getVenueId());
        claim.setStatus(approve ? VenueOwnershipClaim.Status.APPROVED : VenueOwnershipClaim.Status.REJECTED);
        claim.setDecidedAt(Instant.now());
        claim.setDecidedBy(admin);
        claim.setDecisionNote(cleanNote);
        claims.save(claim);
        if (approve && !managers.existsByVenueIdAndUsernameIgnoreCase(venue.getId(), claim.getUsername())) {
            VenueManager manager = new VenueManager();
            manager.setVenueId(venue.getId());
            manager.setUsername(claim.getUsername());
            manager.setCreatedAt(Instant.now());
            managers.save(manager);
            if (verification != null) verification.afterApproval(claim, venue);
        }
        if (approve && claim.getCompanyId() != null) {
            events.publishEvent(new ClaimApprovedForCompany(claim.getCompanyId(), venue.getId(), claim.getUsername()));
        }
        notify(claim.getUsername(), venue.getId(),
                approve ? "Pedido de gestão aprovado" : "Pedido de gestão recusado",
                approve ? "Já podes gerir \"" + venue.getName() + "\" na Jynlo: adiciona os campos e o horário para receberes reservas."
                        : "O teu pedido para gerir \"" + venue.getName() + "\" não foi aprovado."
                        + (cleanNote == null ? "" : " Nota: " + cleanNote));
        return claimView(claim, venue);
    }

    /** Approving a venue its creator runs makes them its manager at once, with an approved claim for the record. */
    @Transactional
    public void grantManagerFromSuggestion(Long venueId, String username, String role, String phone, String admin) {
        Venue venue = venue(venueId);
        VenueOwnershipClaim claim = new VenueOwnershipClaim();
        claim.setVenueId(venueId);
        claim.setUsername(username);
        claim.setRoleDescription(role);
        claim.setContactPhone(phone);
        claim.setStatus(VenueOwnershipClaim.Status.APPROVED);
        claim.setCreatedAt(Instant.now());
        claim.setDecidedAt(Instant.now());
        claim.setDecidedBy(admin);
        claims.save(claim);
        if (!managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) {
            VenueManager manager = new VenueManager();
            manager.setVenueId(venueId);
            manager.setUsername(username);
            manager.setCreatedAt(Instant.now());
            managers.save(manager);
        }
        notify(username, venueId, "O teu recinto está na Jynlo",
                "\"" + venue.getName() + "\" foi aprovado e já o podes gerir: adiciona os campos e o horário para receberes reservas.");
    }

    // ---- Courts and hours (managers) ---------------------------------------------------

    @Transactional(readOnly = true)
    public Offer offer(Long venueId) {
        venue(venueId);
        boolean accepts = accepts(venueId);
        List<CourtView> courtViews = accepts
                ? courts.findByVenueIdAndActiveTrueOrderByIdAsc(venueId).stream().map(VenueBookingService::courtView).toList()
                : List.of();
        List<HoursView> hourViews = accepts ? hoursViews(venueId) : List.of();
        String method = paymentSetups.findById(venueId).map(VenuePaymentSetup::getMethod).orElse(null);
        VenueCancellationPolicy p = policy(venueId);
        return new Offer(venueId, accepts, courtViews, hourViews, accepts ? method : null, null,
                p.getCancelHours(), p.getRefundMode(), accepts || !managers.findByVenueId(venueId).isEmpty());
    }

    @Transactional(readOnly = true)
    public Offer managerOffer(Long venueId, String username) {
        requireSetupAccess(venueId, username);
        Optional<VenuePaymentSetup> setup = paymentSetups.findById(venueId);
        return new Offer(venueId, accepts(venueId),
                courts.findByVenueIdOrderByIdAsc(venueId).stream().filter(c -> c.getRemovedAt() == null)
                        .map(VenueBookingService::courtView).toList(),
                hoursViews(venueId), setup.map(VenuePaymentSetup::getMethod).orElse(null),
                setup.map(VenuePaymentSetup::getMbwayPhone).orElse(null),
                policy(venueId).getCancelHours(), policy(venueId).getRefundMode());
    }

    /** The venue sets its own cancellation rules. */
    @Transactional
    public Offer saveCancellation(Long venueId, String username, CancellationInput input) {
        requireSetupAccess(venueId, username);
        if (policies == null) throw conflict("De momento não é possível guardar as regras.");
        int hours = input == null || input.cancelHours() == null ? 0 : input.cancelHours();
        if (!CANCEL_HOURS.contains(hours)) throw bad("Escolhe um prazo válido para cancelar.");
        String mode = input == null || input.refundMode() == null ? VenueCancellationPolicy.MANUAL : input.refundMode().strip();
        if (!Set.of(VenueCancellationPolicy.ALWAYS, VenueCancellationPolicy.NEVER, VenueCancellationPolicy.MANUAL).contains(mode)) {
            throw bad("Escolhe o que acontece ao pagamento.");
        }
        VenueCancellationPolicy p = policies.findById(venueId).orElseGet(() -> {
            var created = new VenueCancellationPolicy();
            created.setVenueId(venueId);
            return created;
        });
        p.setCancelHours(hours);
        p.setRefundMode(mode);
        p.setUpdatedAt(Instant.now());
        policies.save(p);
        return managerOffer(venueId, username);
    }

    VenueCancellationPolicy policy(Long venueId) {
        if (policies != null && venueId != null) {
            var found = policies.findById(venueId);
            if (found.isPresent()) return found.get();
        }
        return new VenueCancellationPolicy();
    }

    @Transactional
    public Offer saveCourts(Long venueId, String username, List<CourtInput> input) {
        requireSetupAccess(venueId, username);
        List<CourtInput> list = input == null ? List.of() : input;
        if (list.size() > MAX_COURTS) throw bad("Podes ter até " + MAX_COURTS + " campos.");
        Map<Long, VenueCourt> existing = new HashMap<>();
        for (VenueCourt c : courts.findByVenueIdOrderByIdAsc(venueId)) existing.put(c.getId(), c);
        Set<Long> kept = new HashSet<>();
        for (CourtInput in : list) {
            if (in == null) continue;
            String name = in.name() == null ? "" : in.name().strip();
            if (name.isEmpty() || name.length() > 80) throw bad("Cada campo precisa de um nome (até 80 caracteres).");
            String sport = in.sport() == null || in.sport().isBlank() ? null : in.sport().strip();
            if (sport != null && sport.length() > 80) throw bad("A modalidade pode ter até 80 caracteres.");
            Integer price = in.priceCents();
            if (price != null && (price < 0 || price > 100_000)) throw bad("Indica um preço entre 0 e 1000 €.");
            int minutes = in.slotMinutes() == null ? 60 : in.slotMinutes();
            if (minutes != 30 && minutes != 60 && minutes != 90 && minutes != 120) {
                throw bad("A duração de cada reserva tem de ser 30, 60, 90 ou 120 minutos.");
            }
            VenueCourt court;
            if (in.id() != null) {
                court = existing.get(in.id());
                if (court == null) throw bad("Campo desconhecido.");
            } else {
                court = new VenueCourt();
                court.setVenueId(venueId);
                court.setCreatedAt(Instant.now());
            }
            court.setName(name);
            court.setSport(sport);
            court.setPriceCents(price);
            court.setSlotMinutes(minutes);
            court.setActive(in.active() == null || in.active());
            VenueCourt saved = courts.save(court);
            kept.add(saved.getId());
        }
        // Courts left out are removed from the setup but never deleted: past bookings keep their court.
        // A court with bookings still to come cannot be removed until those are cancelled.
        List<VenueBookingRequest> upcoming = bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(venueId, Instant.now());
        for (VenueCourt c : existing.values()) {
            if (kept.contains(c.getId()) || c.getRemovedAt() != null) continue;
            boolean busy = upcoming.stream().anyMatch(b -> c.getId().equals(b.getCourtId()) && HOLDING.contains(b.getStatus()));
            if (busy) {
                throw conflict("O " + c.getName() + " tem reservas marcadas. Cancela-as primeiro ou desliga o campo (“Disponível”).");
            }
            c.setActive(false);
            c.setRemovedAt(Instant.now());
            courts.save(c);
        }
        return managerOffer(venueId, username);
    }

    @Transactional
    public Offer saveHours(Long venueId, String username, List<HoursInput> input) {
        requireSetupAccess(venueId, username);
        List<HoursInput> list = input == null ? List.of() : input;
        Map<Integer, List<LocalTime[]>> byDay = new HashMap<>();
        List<VenueOpeningHours> rows = new ArrayList<>();
        for (HoursInput in : list) {
            if (in == null) continue;
            int day = in.dayOfWeek() == null ? 0 : in.dayOfWeek();
            if (day < 1 || day > 7) throw bad("Dia da semana inválido.");
            LocalTime open = time(in.openTime());
            LocalTime close = time(in.closeTime());
            if (!open.isBefore(close)) throw bad("A hora de abertura tem de ser antes da hora de fecho.");
            List<LocalTime[]> ranges = byDay.computeIfAbsent(day, d -> new ArrayList<>());
            for (LocalTime[] r : ranges) {
                if (open.isBefore(r[1]) && close.isAfter(r[0])) throw bad("Há horários sobrepostos no mesmo dia.");
            }
            if (ranges.size() >= MAX_RANGES_PER_DAY) throw bad("Podes ter até " + MAX_RANGES_PER_DAY + " períodos por dia.");
            ranges.add(new LocalTime[]{open, close});
            VenueOpeningHours row = new VenueOpeningHours();
            row.setVenueId(venueId);
            row.setDayOfWeek((short) day);
            row.setOpenTime(in.openTime().strip());
            row.setCloseTime(in.closeTime().strip());
            rows.add(row);
        }
        hours.deleteByVenueId(venueId);
        hours.flush();
        hours.saveAll(rows);
        return managerOffer(venueId, username);
    }

    /** Manager: how players pay bookings. MBWAY needs a Portuguese mobile number; null clears it (pay at the venue). */
    @Transactional
    public Offer savePayment(Long venueId, String username, String method, String phone) {
        requireSetupAccess(venueId, username);
        if (method == null || method.isBlank()) {
            if (paymentSetups.existsById(venueId)) paymentSetups.deleteById(venueId);
            return managerOffer(venueId, username);
        }
        if (!SessionPaymentService.MBWAY.equals(method) && !SessionPaymentService.IN_PERSON.equals(method)
                && !SessionPaymentService.ONLINE.equals(method)) {
            throw bad("Forma de pagamento inválida");
        }
        if (SessionPaymentService.ONLINE.equals(method) && !onlinePayments.venueCanReceive(venueId)) {
            throw conflict("Ativa primeiro os pagamentos automáticos com a conta Stripe do recinto.");
        }
        VenuePaymentSetup setup = paymentSetups.findById(venueId).orElseGet(() -> {
            VenuePaymentSetup fresh = new VenuePaymentSetup();
            fresh.setVenueId(venueId);
            return fresh;
        });
        setup.setMethod(method);
        setup.setMbwayPhone(SessionPaymentService.MBWAY.equals(method)
                ? SessionPaymentService.normalisePhone(phone == null ? "" : phone) : null);
        setup.setUpdatedAt(Instant.now());
        paymentSetups.save(setup);
        return managerOffer(venueId, username);
    }

    /**
     * Manager: this player can no longer request bookings here (e.g. did not pay). Their pending requests are
     * declined. Private to the venue, like an organiser's exclusion; the player is not told why.
     */
    @Transactional
    public BlockView blockRequester(Long bookingId, String username, String reason) {
        VenueBookingRequest b = booking(bookingId);
        requireManager(b.getVenueId(), username);
        String player = b.getRequesterUsername();
        if (player.equalsIgnoreCase(username) || managers.existsByVenueIdAndUsernameIgnoreCase(b.getVenueId(), player)) {
            throw bad("Não podes bloquear quem gere o recinto.");
        }
        VenuePlayerBlock.Reason why;
        try {
            why = VenuePlayerBlock.Reason.valueOf(reason == null ? "" : reason.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw bad("Escolhe o motivo.");
        }
        VenuePlayerBlock block = blocks.findFirstByVenueIdAndUsernameIgnoreCase(b.getVenueId(), player).orElseGet(() -> {
            VenuePlayerBlock fresh = new VenuePlayerBlock();
            fresh.setVenueId(b.getVenueId());
            fresh.setUsername(player);
            fresh.setBookingId(b.getId());
            fresh.setCreatedBy(username);
            fresh.setCreatedAt(Instant.now());
            return fresh;
        });
        block.setReason(why);
        VenuePlayerBlock saved = blocks.save(block);
        Instant now = Instant.now();
        for (VenueBookingRequest pending : bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(b.getVenueId(), now)) {
            if (pending.getStatus() == VenueBookingRequest.Status.PENDING && pending.getRequesterUsername().equalsIgnoreCase(player)) {
                pending.setStatus(VenueBookingRequest.Status.DECLINED);
                pending.setDecidedAt(now);
                bookings.save(pending);
            }
        }
        return blockView(saved);
    }

    @Transactional(readOnly = true)
    public List<BlockView> blocked(Long venueId, String username) {
        requireManager(venueId, username);
        return blocks.findTop200ByVenueIdOrderByCreatedAtDesc(venueId).stream().map(VenueBookingService::blockView).toList();
    }

    @Transactional
    public List<BlockView> unblock(Long venueId, Long blockId, String username) {
        requireManager(venueId, username);
        blocks.findById(blockId).filter(x -> x.getVenueId().equals(venueId)).ifPresent(blocks::delete);
        return blocked(venueId, username);
    }

    private static BlockView blockView(VenuePlayerBlock x) {
        return new BlockView(x.getId(), x.getUsername(), x.getReason().name(), x.getCreatedAt(), x.getCreatedBy());
    }

    /** Player: "Já paguei" on a confirmed booking (or undo it). */
    @Transactional
    public BookingView markPaid(Long bookingId, String username, boolean paid) {
        VenueBookingRequest b = booking(bookingId);
        if (!b.getRequesterUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem fez a reserva a pode marcar como paga.");
        }
        if (b.getStatus() != VenueBookingRequest.Status.CONFIRMED) throw conflict("Só reservas confirmadas se pagam.");
        if (b.getPaidConfirmedAt() != null && !paid) throw conflict("O recinto já confirmou o pagamento.");
        b.setPaidClaimedAt(paid ? Instant.now() : null);
        bookings.save(b);
        if (paid) {
            String court = courts.findById(b.getCourtId()).map(VenueCourt::getName).orElse("campo");
            for (VenueManager m : managers.findByVenueId(b.getVenueId())) {
                notify(m.getUsername(), b.getVenueId(), "Reserva paga",
                        username + " diz que já pagou o " + court + " de " + when(b.getStartAt()) + ". Confirma quando receberes.");
            }
        }
        return bookingView(b);
    }

    /** Manager: confirm the payment arrived (or undo it). */
    @Transactional
    public BookingView confirmPaid(Long bookingId, String username, boolean paid) {
        VenueBookingRequest b = booking(bookingId);
        requireManager(b.getVenueId(), username);
        if (b.getStatus() != VenueBookingRequest.Status.CONFIRMED) throw conflict("Só reservas confirmadas se pagam.");
        boolean wasConfirmed = b.getPaidConfirmedAt() != null;
        b.setPaidConfirmedAt(paid ? Instant.now() : null);
        bookings.save(b);
        // The player hears it too (until now the change was only visible in their list).
        if (paid && !wasConfirmed) {
            String venueName = venues.findById(b.getVenueId()).map(Venue::getName).orElse("O recinto");
            notify(b.getRequesterUsername(), b.getVenueId(), "Pagamento confirmado",
                    venueName + " confirmou que recebeu o pagamento da reserva de " + when(b.getStartAt()) + ".");
        }
        return bookingView(b);
    }

    @Transactional(readOnly = true)
    public List<ManagedVenue> managedVenues(String username) {
        List<ManagedVenue> result = new ArrayList<>();
        Instant now = Instant.now();
        for (VenueManager m : managers.findByUsernameIgnoreCase(username)) {
            Venue v = venues.findById(m.getVenueId()).orElse(null);
            if (v == null) continue;
            long pending = bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(v.getId(), now).stream()
                    .filter(b -> b.getStatus() == VenueBookingRequest.Status.PENDING).count();
            result.add(new ManagedVenue(v.getId(), v.getName(), v.getCity(), pending, accepts(v.getId())));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<Long> venuesAcceptingBookings() {
        return courts.venuesAcceptingBookings().stream().filter(id -> !paused(id)).toList();
    }

    // ---- Slots and requests ------------------------------------------------------------

    @Transactional(readOnly = true)
    public DaySlots slots(Long venueId, String date) {
        venue(venueId);
        LocalDate day = date(date);
        List<CourtSlots> result = new ArrayList<>();
        if (accepts(venueId)) {
            List<VenueCourt> active = courts.findByVenueIdAndActiveTrueOrderByIdAsc(venueId);
            Instant dayStart = day.atStartOfDay(ZONE).toInstant();
            Instant dayEnd = day.plusDays(1).atStartOfDay(ZONE).toInstant();
            List<VenueBookingRequest> held = bookings.holdingInVenue(venueId, dayStart, dayEnd, HOLDING);
            for (VenueCourt court : active) {
                List<Slot> slots = new ArrayList<>();
                for (Instant[] s : candidateSlots(venueId, court, day)) {
                    boolean taken = held.stream().anyMatch(b -> b.getCourtId().equals(court.getId())
                            && b.getStartAt().isBefore(s[1]) && b.getEndAt().isAfter(s[0]));
                    slots.add(new Slot(s[0], s[1], !taken));
                }
                result.add(new CourtSlots(court.getId(), court.getName(), court.getSport(), court.getPriceCents(),
                        court.getSlotMinutes(), slots));
            }
        }
        return new DaySlots(venueId, day.toString(), result);
    }

    /**
     * Free slots across every venue that takes Jynlo bookings, for one day, optionally narrowed to a
     * sport, a city/district and a time window. Only free slots are returned, earliest venues first.
     */
    @Transactional(readOnly = true)
    public List<VenueAvailability> search(String date, String sport, String place, String from, String to) {
        LocalDate day = date(date);
        String sportKey = fold(sport);
        String placeKey = fold(place);
        LocalTime fromTime = from == null || from.isBlank() ? null : time(from);
        LocalTime toTime = to == null || to.isBlank() ? null : time(to);
        List<VenueAvailability> result = new ArrayList<>();
        for (Long venueId : venuesAcceptingBookings()) {
            Venue venue = venues.findById(venueId).orElse(null);
            if (venue == null || !accepts(venueId)) continue;
            if (!placeKey.isEmpty() && !fold(venue.getCity()).contains(placeKey)
                    && !fold(venue.getDistrict()).contains(placeKey) && !fold(venue.getName()).contains(placeKey)) continue;
            List<CourtSlots> open = new ArrayList<>();
            for (CourtSlots court : slots(venueId, day.toString()).courts()) {
                if (!sportKey.isEmpty()) {
                    String courtSport = court.sport() == null ? venue.getSports() : court.sport();
                    if (!fold(courtSport).contains(sportKey)) continue;
                }
                List<Slot> free = court.slots().stream().filter(Slot::free).filter(s -> {
                    LocalTime t = s.start().atZone(ZONE).toLocalTime();
                    return (fromTime == null || !t.isBefore(fromTime)) && (toTime == null || t.isBefore(toTime));
                }).toList();
                if (!free.isEmpty()) {
                    open.add(new CourtSlots(court.courtId(), court.name(), court.sport(), court.priceCents(),
                            court.slotMinutes(), free));
                }
            }
            if (open.isEmpty()) continue;
            String method = paymentSetups.findById(venueId).map(VenuePaymentSetup::getMethod).orElse(null);
            VenueCancellationPolicy rules = policy(venueId);
            result.add(new VenueAvailability(venueId, venue.getName(), venue.getCity(), venue.getDistrict(),
                    venue.getLatitude(), venue.getLongitude(), method, open, rules.getCancelHours(), rules.getRefundMode()));
        }
        result.sort(Comparator.comparing((VenueAvailability v) -> v.courts().stream()
                .map(c -> c.slots().get(0).start()).min(Comparator.naturalOrder()).orElse(Instant.MAX))
                .thenComparing(VenueAvailability::name, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        return result;
    }

    /** Links one of my bookings to a game I organise, so the game shows the court as booked once confirmed. */
    @Transactional
    public BookingView linkSession(Long bookingId, String username, Long sessionId) {
        VenueBookingRequest b = booking(bookingId);
        if (username == null || !b.getRequesterUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Esta reserva não é tua.");
        }
        if (b.getStatus() != VenueBookingRequest.Status.PENDING && b.getStatus() != VenueBookingRequest.Status.CONFIRMED) {
            throw conflict("Esta reserva já não está ativa.");
        }
        if (sessionId == null) throw bad("Escolhe o jogo.");
        b.setSessionId(organisedSession(sessionId, username));
        bookings.save(b);
        if (b.getStatus() == VenueBookingRequest.Status.CONFIRMED) markSessionCourt(sessionId, true);
        return bookingView(b);
    }

    static String fold(String value) {
        if (value == null) return "";
        return java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
    }

    @Transactional
    public BookingView request(Long venueId, String username, Long courtId, String startAt, Long sessionId, String note) {
        Venue venue = venue(venueId);
        if (!accepts(venueId)) throw conflict("Este recinto ainda não aceita reservas na Jynlo.");
        if (username != null && blocks.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Este recinto não aceita pedidos de reserva teus.");
        }
        if (courtId == null) throw bad("Escolhe um campo.");
        VenueCourt court = courts.lockById(courtId)
                .orElseThrow(() -> bad("Campo desconhecido."));
        if (!court.getVenueId().equals(venueId) || !court.isActive()) throw bad("Este campo não está disponível.");
        final Instant start = parseInstant(startAt);
        LocalDate day = start.atZone(ZONE).toLocalDate();
        Instant[] slot = candidateSlots(venueId, court, day).stream()
                .filter(s -> s[0].equals(start)).findFirst()
                .orElseThrow(() -> bad("Esse horário não está disponível neste campo."));
        if (!bookings.overlapping(courtId, slot[0], slot[1], HOLDING).isEmpty()) {
            throw conflict("Esse horário acabou de ser pedido por outra pessoa. Escolhe outro.");
        }
        if (bookings.countByRequesterUsernameIgnoreCaseAndStatusAndStartAtAfter(
                username, VenueBookingRequest.Status.PENDING, Instant.now()) >= MAX_PENDING_REQUESTS) {
            throw bad("Já tens vários pedidos à espera de resposta. Aguarda antes de pedir mais.");
        }
        String cleanNote = note == null || note.isBlank() ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 300) throw bad("A mensagem pode ter até 300 caracteres.");
        Long linkedSession = sessionId == null ? null : organisedSession(sessionId, username);
        VenueBookingRequest request = new VenueBookingRequest();
        request.setVenueId(venueId);
        request.setCourtId(courtId);
        request.setRequesterUsername(username);
        request.setStartAt(slot[0]);
        request.setEndAt(slot[1]);
        request.setStatus(VenueBookingRequest.Status.PENDING);
        request.setPriceCents(court.getPriceCents());
        request.setPlayerNote(cleanNote);
        request.setSessionId(linkedSession);
        request.setCreatedAt(Instant.now());
        // Automatic payment: the player pays now and the payment confirms the booking; the venue hears of it then.
        boolean payNow = paysOnBooking(venueId, court.getPriceCents());
        if (payNow) request.setPayBy(Instant.now().plus(PAY_HOLD));
        VenueBookingRequest saved = bookings.save(request);
        if (!payNow) for (VenueManager m : managers.findByVenueId(venueId)) {
            notify(m.getUsername(), venueId, "Novo pedido de reserva",
                    username + " pediu o " + court.getName() + " em " + when(slot[0]) + ".");
        }
        return bookingView(saved, venue, court);
    }

    @Transactional(readOnly = true)
    public List<BookingView> mine(String username) {
        return bookings.findTop100ByRequesterUsernameIgnoreCaseOrderByStartAtDesc(username).stream()
                .map(this::bookingView).toList();
    }

    @Transactional(readOnly = true)
    public List<BookingView> venueRequests(Long venueId, String username) {
        requireSetupAccess(venueId, username);
        return bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(venueId, Instant.now().minus(Duration.ofDays(1)))
                .stream().map(this::bookingView).toList();
    }

    /** Venue managers: give back what the player paid in the app for this booking. */
    @Transactional
    public BookingView refund(Long bookingId, String username) {
        VenueBookingRequest b = booking(bookingId);
        requireManager(b.getVenueId(), username);
        if (onlinePayments == null || onlinePayments.refundBooking(b.getId()) == 0) {
            throw conflict("Esta reserva não tem pagamentos na app para devolver.");
        }
        notify(b.getRequesterUsername(), b.getVenueId(), "Pagamento devolvido",
                "O pagamento da reserva de " + when(b.getStartAt()) + " foi devolvido.");
        return bookingView(booking(bookingId));
    }

    private void refundAfterCommit(Long bookingId) {
        var payments = onlinePayments;
        if (payments == null || bookingId == null) return;
        com.example.desporto24.service.payment.AfterCommit.run(() -> {
            try { payments.refundBooking(bookingId); }
            catch (RuntimeException ignored) { /* the venue can still refund from the booking */ }
        });
    }

    @Transactional
    public BookingView cancel(Long bookingId, String username) {
        VenueBookingRequest b = booking(bookingId);
        if (!b.getRequesterUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem fez o pedido o pode cancelar.");
        }
        if (!HOLDING.contains(b.getStatus())) throw conflict("Este pedido já não está ativo.");
        if (!b.getStartAt().isAfter(Instant.now())) throw conflict("Esta reserva já começou.");
        boolean wasConfirmed = b.getStatus() == VenueBookingRequest.Status.CONFIRMED;
        VenueCancellationPolicy rules = policy(b.getVenueId());
        // The venue's deadline applies to confirmed bookings; a request not yet answered can always be withdrawn.
        if (wasConfirmed && rules.getCancelHours() > 0
                && Instant.now().isAfter(b.getStartAt().minus(Duration.ofHours(rules.getCancelHours())))) {
            throw conflict("O recinto só aceita cancelamentos até " + rules.getCancelHours()
                    + " h antes. Fala diretamente com o recinto.");
        }
        b.setStatus(VenueBookingRequest.Status.CANCELLED);
        b.setDecidedAt(Instant.now());
        bookings.save(b);
        if (wasConfirmed) markSessionCourt(b.getSessionId(), false);
        // Nothing was given for an unanswered request, so it is always refunded; otherwise the venue's rule decides.
        boolean refunded = !wasConfirmed || VenueCancellationPolicy.ALWAYS.equals(rules.getRefundMode());
        if (refunded) refundAfterCommit(b.getId());
        String court = courts.findById(b.getCourtId()).map(VenueCourt::getName).orElse("campo");
        String hint = wasConfirmed && VenueCancellationPolicy.MANUAL.equals(rules.getRefundMode())
                ? " Se pagou na app, podes devolver o pagamento na reserva." : "";
        for (VenueManager m : managers.findByVenueId(b.getVenueId())) {
            notify(m.getUsername(), b.getVenueId(), "Reserva cancelada",
                    username + " cancelou o " + court + " em " + when(b.getStartAt()) + "." + hint);
        }
        return bookingView(b);
    }

    /**
     * The venue cancels a booking (confirmed or not yet answered) with a reason. Whether an in-app payment goes back
     * is the venue's choice; the player is told either way.
     */
    @Transactional
    public BookingView cancelByVenue(Long bookingId, String username, String reason, boolean refund) {
        VenueBookingRequest b = booking(bookingId);
        requireManager(b.getVenueId(), username);
        if (!HOLDING.contains(b.getStatus())) throw conflict("Esta reserva já não está ativa.");
        String why = reason == null ? "" : reason.strip();
        if (why.length() < 3 || why.length() > 300) throw bad("Indica o motivo (3 a 300 caracteres).");
        boolean wasConfirmed = b.getStatus() == VenueBookingRequest.Status.CONFIRMED;
        b.setStatus(VenueBookingRequest.Status.CANCELLED);
        b.setOwnerNote(why);
        b.setDecidedAt(Instant.now());
        bookings.save(b);
        if (wasConfirmed) markSessionCourt(b.getSessionId(), false);
        if (refund) refundAfterCommit(b.getId());
        String venueName = venues.findById(b.getVenueId()).map(Venue::getName).orElse("O recinto");
        notify(b.getRequesterUsername(), b.getVenueId(), "Reserva cancelada pelo recinto",
                venueName + " cancelou a tua reserva para " + when(b.getStartAt()) + ". Motivo: " + why
                        + (refund ? " Se pagaste na app, o pagamento vai ser devolvido." : ""));
        return bookingView(b);
    }

    @Transactional
    public BookingView decide(Long bookingId, String username, boolean confirm, String note) {
        VenueBookingRequest b = booking(bookingId);
        requireManager(b.getVenueId(), username);
        if (b.getStatus() != VenueBookingRequest.Status.PENDING) throw conflict("Este pedido já foi respondido.");
        if (b.getPayBy() != null) throw conflict("O jogador está a pagar esta reserva. Fica confirmada sozinha quando o pagamento chegar.");
        String cleanNote = note == null || note.isBlank() ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 300) throw bad("A mensagem pode ter até 300 caracteres.");
        if (confirm) {
            courts.lockById(b.getCourtId());
            boolean clash = bookings.overlapping(b.getCourtId(), b.getStartAt(), b.getEndAt(),
                    List.of(VenueBookingRequest.Status.CONFIRMED)).stream().anyMatch(o -> !o.getId().equals(b.getId()));
            if (clash) throw conflict("Já confirmaste outra reserva para esse horário neste campo.");
        }
        b.setStatus(confirm ? VenueBookingRequest.Status.CONFIRMED : VenueBookingRequest.Status.DECLINED);
        b.setOwnerNote(cleanNote);
        b.setDecidedAt(Instant.now());
        bookings.save(b);
        if (confirm) markSessionCourt(b.getSessionId(), true);
        else refundAfterCommit(b.getId());
        String venueName = venues.findById(b.getVenueId()).map(Venue::getName).orElse("o recinto");
        notify(b.getRequesterUsername(), b.getVenueId(),
                confirm ? "Reserva confirmada" : "Reserva recusada",
                (confirm ? venueName + " confirmou a tua reserva para " : venueName + " não pode aceitar a tua reserva para ")
                        + when(b.getStartAt()) + "." + (confirm ? paymentHint(b) : "")
                        + (cleanNote == null ? "" : " Nota: " + cleanNote));
        return bookingView(b);
    }

    // ---- Automatic payment: pay when booking ------------------------------------------

    /** The venue takes automatic payments and the court has a price: the player pays when asking. */
    boolean paysOnBooking(Long venueId, Integer priceCents) {
        if (onlinePayments == null || priceCents == null || priceCents < 50) return false;
        boolean online = paymentSetups.findById(venueId).map(VenuePaymentSetup::getMethod)
                .map(SessionPaymentService.ONLINE::equals).orElse(false);
        return online && onlinePayments.venueCanReceive(venueId);
    }

    /** The payment arrived: a booking that waited for it is confirmed; one already released gets its money back. */
    @org.springframework.context.event.EventListener
    @Transactional
    public void onBookingPaid(com.example.desporto24.service.payment.VenueOnlinePaymentService.BookingPaid event) {
        VenueBookingRequest b = event == null || event.bookingId() == null ? null : bookings.findById(event.bookingId()).orElse(null);
        if (b == null || b.getPayBy() == null) return;
        if (b.getStatus() == VenueBookingRequest.Status.PENDING) {
            b.setStatus(VenueBookingRequest.Status.CONFIRMED);
            b.setPayBy(null);
            b.setDecidedAt(Instant.now());
            bookings.save(b);
            markSessionCourt(b.getSessionId(), true);
            String court = courts.findById(b.getCourtId()).map(VenueCourt::getName).orElse("campo");
            String venueName = venues.findById(b.getVenueId()).map(Venue::getName).orElse("O recinto");
            for (VenueManager m : managers.findByVenueId(b.getVenueId())) {
                notify(m.getUsername(), b.getVenueId(), "Nova reserva paga",
                        b.getRequesterUsername() + " reservou e pagou o " + court + " em " + when(b.getStartAt()) + ".");
            }
            notify(b.getRequesterUsername(), b.getVenueId(), "Reserva confirmada",
                    "Pagamento recebido. A tua reserva em " + venueName + " para " + when(b.getStartAt()) + " está confirmada.");
        } else {
            // Paid after the slot was released or the request withdrawn: nothing was given, so the money goes back.
            b.setPayBy(null);
            bookings.save(b);
            refundAfterCommit(b.getId());
            notify(b.getRequesterUsername(), b.getVenueId(), "Pagamento devolvido",
                    "O pagamento chegou depois de o pedido ter terminado, por isso vai ser devolvido.");
        }
    }

    /** Requests whose automatic payment never came give their slot back. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString = "${jynlo.venues.pay-hold-check-ms:60000}",
            initialDelayString = "${jynlo.venues.pay-hold-initial-delay-ms:45000}")
    @Transactional
    public void releaseUnpaid() {
        for (VenueBookingRequest b : bookings.findTop100ByStatusAndPayByBefore(VenueBookingRequest.Status.PENDING, Instant.now())) {
            b.setStatus(VenueBookingRequest.Status.CANCELLED);
            b.setOwnerNote("O pagamento não foi concluído a tempo.");
            b.setDecidedAt(Instant.now());
            bookings.save(b);
            notify(b.getRequesterUsername(), b.getVenueId(), "Reserva não concluída",
                    "O pagamento da reserva para " + when(b.getStartAt()) + " não foi concluído a tempo e o horário ficou livre.");
        }
    }

    // ---- The venue's presence on Jynlo: no costs, no lock-in -------------------------

    /**
     * Pause (or resume) new bookings. Courts, hours and payment stay as they are; players just stop seeing free slots.
     * Requests already made and confirmed bookings are not touched.
     */
    @Transactional
    public ManagementStatus pause(Long venueId, String username, boolean paused) {
        requireManager(venueId, username);
        if (pauses == null) throw conflict("De momento não é possível pausar as reservas.");
        if (paused) {
            if (pauses.findById(venueId).isEmpty()) {
                var row = new com.example.desporto24.model.venue.VenueBookingPause();
                row.setVenueId(venueId);
                row.setPausedAt(Instant.now());
                row.setPausedBy(username);
                pauses.save(row);
            }
        } else {
            pauses.deleteById(venueId);
        }
        return status(venueId, username);
    }

    /**
     * Stop managing the venue. The venue page stays in the directory as it was. When the last manager leaves,
     * open requests are declined (with any in-app payment refunded) and players with confirmed bookings are told
     * that the booking stands with the venue itself.
     */
    @Transactional
    public void leave(Long venueId, String username) {
        requireManager(venueId, username);
        List<VenueManager> all = managers.findByVenueId(venueId);
        all.stream().filter(m -> m.getUsername().equalsIgnoreCase(username)).forEach(managers::delete);
        boolean lastOne = all.stream().noneMatch(m -> !m.getUsername().equalsIgnoreCase(username));
        if (!lastOne) return;
        if (pauses != null) pauses.findById(venueId).ifPresent(pauses::delete);
        String venueName = venue(venueId).getName();
        Instant now = Instant.now();
        for (VenueBookingRequest b : bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(venueId, now)) {
            if (b.getStatus() == VenueBookingRequest.Status.PENDING) {
                b.setStatus(VenueBookingRequest.Status.DECLINED);
                b.setOwnerNote("O recinto deixou de receber reservas pela Jynlo.");
                b.setDecidedAt(now);
                bookings.save(b);
                refundAfterCommit(b.getId());
                notify(b.getRequesterUsername(), venueId, "Reserva recusada",
                        venueName + " deixou de receber reservas pela Jynlo, por isso o teu pedido para "
                                + when(b.getStartAt()) + " foi recusado.");
            } else if (b.getStatus() == VenueBookingRequest.Status.CONFIRMED) {
                notify(b.getRequesterUsername(), venueId, "Reserva mantém-se",
                        venueName + " deixou de gerir as reservas pela Jynlo. A tua reserva para "
                                + when(b.getStartAt()) + " continua combinada com o recinto; fala com eles se precisares de alterar.");
            }
        }
    }

    private boolean paused(Long venueId) {
        return pauses != null && venueId != null && pauses.existsById(venueId);
    }

    private List<VenueBookingRequest> upcomingConfirmed(Long venueId) {
        return bookings.findTop200ByVenueIdAndStartAtAfterOrderByStartAtAsc(venueId, Instant.now()).stream()
                .filter(b -> b.getStatus() == VenueBookingRequest.Status.CONFIRMED).toList();
    }

    // ---- Helpers -----------------------------------------------------------------------

    boolean accepts(Long venueId) {
        return !paused(venueId) && !managers.findByVenueId(venueId).isEmpty()
                && !courts.findByVenueIdAndActiveTrueOrderByIdAsc(venueId).isEmpty()
                && !hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(venueId).isEmpty();
    }

    /** Every slot of this court on that day, from the opening hours, still bookable (in the future). */
    List<Instant[]> candidateSlots(Long venueId, VenueCourt court, LocalDate day) {
        List<Instant[]> slots = new ArrayList<>();
        int weekday = day.getDayOfWeek().getValue();
        Instant earliest = Instant.now().plus(MIN_NOTICE);
        Duration length = Duration.ofMinutes(court.getSlotMinutes());
        for (VenueOpeningHours h : hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(venueId)) {
            if (h.getDayOfWeek() != weekday) continue;
            LocalTime open = LocalTime.parse(h.getOpenTime());
            LocalTime close = LocalTime.parse(h.getCloseTime());
            LocalDateTime cursor = day.atTime(open);
            LocalDateTime end = day.atTime(close);
            while (!cursor.plus(length).isAfter(end)) {
                Instant s = cursor.atZone(ZONE).toInstant();
                if (!s.isBefore(earliest)) slots.add(new Instant[]{s, s.plus(length)});
                cursor = cursor.plus(length);
            }
        }
        return slots;
    }

    private Long organisedSession(Long sessionId, String username) {
        Session session = sessions.findById(sessionId).orElseThrow(() -> bad("Jogo desconhecido."));
        Profile me = profiles.findUserByUsername(username).orElseThrow(() -> bad("Conta não encontrada."));
        boolean organiser = session.getProfile() != null && session.getProfile().getId() != null
                && session.getProfile().getId().equals(me.getId());
        if (!organiser) throw bad("Só o organizador pode ligar uma reserva ao jogo.");
        return sessionId;
    }

    private void markSessionCourt(Long sessionId, boolean booked) {
        if (sessionId == null) return;
        SessionCourtBooking row = sessionCourtBookings.findById(sessionId).orElseGet(() -> {
            SessionCourtBooking fresh = new SessionCourtBooking();
            fresh.setSessionId(sessionId);
            return fresh;
        });
        row.setBooked(booked);
        row.setBookedAt(booked ? Instant.now() : null);
        row.setUpdatedAt(Instant.now());
        sessionCourtBookings.save(row);
    }

    private void notify(String username, Long venueId, String subject, String message) {
        if (username == null || username.isBlank()) return;
        Notifications n = new Notifications();
        n.setUsername(username);
        n.setSubject(subject);
        n.setMessage(message);
        n.setGreeting("");
        n.setSignature("");
        n.setCreatedAt(Instant.now().toString());
        n.setNormalMessage(true);
        n.setType(NotificationType.VENUE_BOOKING);
        n.setVenueId(venueId);
        n.setRead(false);
        if (!preferences.allowsInApp(username, n)) return;
        Notifications saved = notifications.save(n);
        if (saved != null && saved.getId() != null) {
            events.publishEvent(new MobilePushDeliveryService.StoredNotification(
                    saved.getUsername(), saved.getId(), NotificationType.VENUE_BOOKING.name(), null, null, null, true));
        }
    }

    /**
     * Courts, opening hours and payment can also be filled in by a Jynlo administrator, so the team can set a venue
     * up on its behalf. Bookings still only open once the venue has an approved manager (see {@link #accepts}),
     * and only managers confirm or decline requests.
     */
    public void requireSetupAccess(Long venueId, String username) {
        venue(venueId);
        if (username != null && (managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username) || admin(username))) return;
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem gere o recinto pode fazer isto.");
    }

    /** Checked in the database on each call, like AdminCurrentRoleGuard. */
    private boolean admin(String username) {
        if (username == null || username.isBlank()) return false;
        return profiles.findUserByUsernameIgnoreCase(username)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()) && Boolean.TRUE.equals(p.getNotLocked())
                        && p.getModerationSuspendedAt() == null
                        && ("ROLE_ADMIN".equals(p.getRole()) || "ROLE_SUPER_ADMIN".equals(p.getRole())))
                .isPresent();
    }

    public void requireManager(Long venueId, String username) {
        venue(venueId);
        if (username == null || !managers.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem gere o recinto pode fazer isto.");
        }
    }

    private Venue venue(Long venueId) {
        if (venueId == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recinto não encontrado");
        return venues.findById(venueId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recinto não encontrado"));
    }

    private VenueBookingRequest booking(Long id) {
        if (id == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Reserva não encontrada");
        return bookings.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reserva não encontrada"));
    }

    private List<HoursView> hoursViews(Long venueId) {
        return hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(venueId).stream()
                .map(h -> new HoursView(h.getDayOfWeek(), h.getOpenTime(), h.getCloseTime())).toList();
    }

    private static CourtView courtView(VenueCourt c) {
        return new CourtView(c.getId(), c.getName(), c.getSport(), c.getPriceCents(), c.getSlotMinutes(), c.isActive());
    }

    private ClaimView claimView(VenueOwnershipClaim c, Venue venue) {
        String companyName = c.getCompanyId() == null || companyRepository == null ? null
                : companyRepository.findById(c.getCompanyId()).map(x -> x.getName()).orElse(null);
        return new ClaimView(c.getId(), c.getVenueId(), venue == null ? null : venue.getName(),
                venue == null ? null : venue.getCity(), c.getUsername(), c.getRoleDescription(), c.getContactPhone(),
                c.getStatus().name(), c.getCreatedAt(), c.getDecidedAt(), c.getDecidedBy(), c.getDecisionNote(),
                c.getCompanyId(), companyName);
    }

    private BookingView bookingView(VenueBookingRequest b) {
        return bookingView(b, venues.findById(b.getVenueId()).orElse(null), courts.findById(b.getCourtId()).orElse(null));
    }

    private BookingView bookingView(VenueBookingRequest b, Venue venue, VenueCourt court) {
        Optional<VenuePaymentSetup> setup = paymentSetups.findById(b.getVenueId());
        // The MB WAY number is shown once the venue confirmed the booking: only then is there something to pay.
        boolean payable = b.getStatus() == VenueBookingRequest.Status.CONFIRMED;
        return new BookingView(b.getId(), b.getVenueId(), venue == null ? null : venue.getName(), b.getCourtId(),
                court == null ? null : court.getName(), b.getRequesterUsername(), b.getStartAt(), b.getEndAt(),
                b.getStatus().name(), b.getPriceCents(), b.getPlayerNote(), b.getOwnerNote(), b.getSessionId(),
                b.getCreatedAt(), b.getDecidedAt(), setup.map(VenuePaymentSetup::getMethod).orElse(null),
                payable ? setup.map(VenuePaymentSetup::getMbwayPhone).orElse(null) : null,
                b.getPaidClaimedAt(), b.getPaidConfirmedAt(), b.getPayBy());
    }

    private String paymentHint(VenueBookingRequest b) {
        Optional<VenuePaymentSetup> setup = paymentSetups.findById(b.getVenueId());
        if (setup.isPresent() && SessionPaymentService.MBWAY.equals(setup.get().getMethod()) && setup.get().getMbwayPhone() != null) {
            String amount = b.getPriceCents() == null ? "" : " (" + euros(b.getPriceCents()) + ")";
            return " Paga por MB WAY para " + setup.get().getMbwayPhone() + amount + ".";
        }
        return " Pagas no recinto.";
    }

    static String euros(int cents) {
        return String.format(Locale.ROOT, "%d,%02d €", cents / 100, cents % 100);
    }

    static String when(Instant instant) {
        ZonedDateTime t = instant.atZone(ZONE);
        return String.format(Locale.ROOT, "%02d/%02d às %02d:%02d",
                t.getDayOfMonth(), t.getMonthValue(), t.getHour(), t.getMinute());
    }

    private static Instant parseInstant(String value) {
        if (value == null || value.isBlank()) throw bad("Escolhe um horário.");
        try {
            return Instant.parse(value.strip());
        } catch (DateTimeParseException invalid) {
            throw bad("Escolhe um horário.");
        }
    }

    private static LocalTime time(String value) {
        if (value == null || !TIME.matcher(value.strip()).matches()) throw bad("Indica as horas no formato HH:mm.");
        return LocalTime.parse(value.strip());
    }

    private static LocalDate date(String value) {
        LocalDate today = LocalDate.now(ZONE);
        LocalDate day;
        try {
            day = value == null || value.isBlank() ? today : LocalDate.parse(value.strip());
        } catch (DateTimeParseException invalid) {
            throw bad("Data inválida.");
        }
        if (day.isBefore(today) || day.isAfter(today.plusDays(BOOKING_WINDOW_DAYS))) {
            throw bad("Escolhe um dia entre hoje e os próximos " + BOOKING_WINDOW_DAYS + " dias.");
        }
        return day;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
