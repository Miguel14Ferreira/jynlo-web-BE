package com.example.desporto24.service;

import com.example.desporto24.model.company.Company;
import com.example.desporto24.model.company.CompanyMember;
import com.example.desporto24.model.company.CompanyVenue;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.model.venue.VenueManager;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.company.CompanyMemberRepository;
import com.example.desporto24.repository.company.CompanyRepository;
import com.example.desporto24.repository.company.CompanyVenueRepository;
import com.example.desporto24.repository.venue.VenueManagerRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Company accounts: a business or council with several venues, managed by people with their own
 * Jynlo accounts (no account switching). Members get the venue panel of every company venue.
 */
@Service
@RequiredArgsConstructor
public class CompanyService {
    private static final Pattern NIF = Pattern.compile("^[0-9]{9}$");
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,190}\\.[^\\s@]{2,24}$");
    private static final Pattern PHONE = Pattern.compile("^[+0-9 ()-]{9,20}$");
    static final int MAX_COMPANIES_PER_PERSON = 5;

    private final CompanyRepository companies;
    private final CompanyMemberRepository members;
    private final CompanyVenueRepository companyVenues;
    private final VenueManagerRepository venueManagers;
    private final VenueRepository venues;
    private final ProfileRepository profiles;
    private final VenueBookingService bookings;
    private final VenueStatsService stats;

    public record CompanyInput(String name, String kind, String nif, String description, String contactEmail,
                               String contactPhone, String website, String billingAddress) {}
    public record MemberView(String username, String role, Instant since) {}
    public record VenueView(Long venueId, String name, String city, long pendingRequests, boolean acceptsBookings) {}
    public record CompanyView(Long id, String name, String kind, String nif, String description, String contactEmail,
                              String contactPhone, String website, String billingAddress, boolean verified,
                              String myRole, List<MemberView> members, List<VenueView> venues) {}
    public record MyCompany(Long id, String name, String role, boolean verified, int venues) {}
    public record VenueSummary(Long venueId, String name, String city, long pendingRequests, int confirmed,
                               Integer occupancyPercent, long estimatedRevenueCents, long unpaidPastCents, int players) {}
    public record Overview(Long companyId, int days, int confirmed, Integer occupancyPercent, long estimatedRevenueCents,
                           long unpaidPastCents, long pendingRequests, List<VenueSummary> venues) {}
    public record PublicVenue(Long venueId, String name, String city) {}
    public record PublicCompany(Long id, String name, String kind, String description, String website, boolean verified,
                                List<PublicVenue> venues) {}
    public record AdminCompany(Long id, String name, String kind, String nif, String createdBy, Instant createdAt,
                               boolean verified, int venues) {}

    @Transactional
    public CompanyView create(String username, CompanyInput in) {
        requireProfile(username);
        if (members.findByUsernameIgnoreCase(username).size() >= MAX_COMPANIES_PER_PERSON) {
            throw bad("Podes gerir até " + MAX_COMPANIES_PER_PERSON + " empresas.");
        }
        Company c = new Company();
        apply(c, in);
        c.setCreatedBy(username);
        c.setCreatedAt(Instant.now());
        c = companies.save(c);
        CompanyMember owner = new CompanyMember();
        owner.setCompanyId(c.getId());
        owner.setUsername(username);
        owner.setRole(CompanyMember.Role.OWNER);
        owner.setCreatedAt(Instant.now());
        members.save(owner);
        return view(c, username);
    }

    @Transactional(readOnly = true)
    public List<MyCompany> mine(String username) {
        List<MyCompany> out = new ArrayList<>();
        for (CompanyMember m : members.findByUsernameIgnoreCase(username)) {
            companies.findById(m.getCompanyId()).ifPresent(c -> out.add(new MyCompany(c.getId(), c.getName(),
                    m.getRole().name(), c.isVerified(), companyVenues.findByCompanyIdOrderByCreatedAtAsc(c.getId()).size())));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public CompanyView get(Long id, String username) {
        member(id, username);
        return view(company(id), username);
    }

    @Transactional
    public CompanyView update(Long id, String username, CompanyInput in) {
        requireOwner(id, username);
        Company c = company(id);
        boolean identityChanged = !c.getName().equals(clean(in.name(), 120)) || !java.util.Objects.equals(c.getNif(), clean(in.nif(), 20));
        apply(c, in);
        // A verified badge is about who the company is: changing its name or NIF needs a new check.
        if (identityChanged) c.setVerified(false);
        companies.save(c);
        return view(c, username);
    }

    @Transactional
    public CompanyView addMember(Long id, String username, String newMember, String role) {
        requireOwner(id, username);
        String target = clean(newMember, 120).replaceFirst("^@", "");
        if (target.isEmpty()) throw bad("Indica o @utilizador.");
        var profile = profiles.findUserByUsernameIgnoreCase(target)
                .orElseThrow(() -> bad("Não encontrámos @" + target + " na Jynlo."));
        if (members.findByCompanyIdAndUsernameIgnoreCase(id, profile.getUsername()).isPresent()) {
            throw bad("@" + profile.getUsername() + " já faz parte da empresa.");
        }
        CompanyMember m = new CompanyMember();
        m.setCompanyId(id);
        m.setUsername(profile.getUsername());
        m.setRole(parseRole(role));
        m.setCreatedAt(Instant.now());
        members.save(m);
        for (CompanyVenue cv : companyVenues.findByCompanyIdOrderByCreatedAtAsc(id)) grantVenue(id, cv.getVenueId(), m.getUsername());
        return view(company(id), username);
    }

    @Transactional
    public CompanyView changeRole(Long id, String username, String target, String role) {
        requireOwner(id, username);
        CompanyMember m = members.findByCompanyIdAndUsernameIgnoreCase(id, target)
                .orElseThrow(() -> bad("Esta pessoa não faz parte da empresa."));
        CompanyMember.Role next = parseRole(role);
        if (m.getRole() == CompanyMember.Role.OWNER && next != CompanyMember.Role.OWNER
                && members.countByCompanyIdAndRole(id, CompanyMember.Role.OWNER) <= 1) {
            throw bad("A empresa precisa de pelo menos um dono.");
        }
        m.setRole(next);
        members.save(m);
        return view(company(id), username);
    }

    @Transactional
    public CompanyView removeMember(Long id, String username, String target) {
        boolean self = username.equalsIgnoreCase(target);
        if (!self) requireOwner(id, username); else member(id, username);
        CompanyMember m = members.findByCompanyIdAndUsernameIgnoreCase(id, target)
                .orElseThrow(() -> bad("Esta pessoa não faz parte da empresa."));
        if (m.getRole() == CompanyMember.Role.OWNER && members.countByCompanyIdAndRole(id, CompanyMember.Role.OWNER) <= 1) {
            throw bad("A empresa precisa de pelo menos um dono. Passa a posição de dono a outra pessoa antes de sair.");
        }
        members.delete(m);
        venueManagers.deleteAll(venueManagers.findByCompanyIdAndUsernameIgnoreCase(id, m.getUsername()));
        return self ? null : view(company(id), username);
    }

    /** Only venues the person already manages (verified through the usual claim) can join a company. */
    @Transactional
    public CompanyView addVenue(Long id, String username, Long venueId) {
        member(id, username);
        Venue v = venues.findById(venueId).orElseThrow(() -> bad("Recinto não encontrado."));
        if (!venueManagers.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Só podes juntar recintos que já geres. Pede primeiro a gestão do recinto na página dele.");
        }
        companyVenues.findByVenueId(venueId).ifPresent(existing -> {
            if (existing.getCompanyId().equals(id)) throw bad("Este recinto já está na empresa.");
            throw bad("Este recinto já pertence a outra empresa.");
        });
        CompanyVenue cv = new CompanyVenue();
        cv.setCompanyId(id);
        cv.setVenueId(v.getId());
        cv.setCreatedAt(Instant.now());
        companyVenues.save(cv);
        for (CompanyMember m : members.findByCompanyIdOrderByCreatedAtAsc(id)) grantVenue(id, v.getId(), m.getUsername());
        return view(company(id), username);
    }

    @Transactional
    public CompanyView removeVenue(Long id, String username, Long venueId) {
        requireOwner(id, username);
        CompanyVenue cv = companyVenues.findByCompanyIdAndVenueId(id, venueId)
                .orElseThrow(() -> bad("Este recinto não está na empresa."));
        companyVenues.delete(cv);
        venueManagers.deleteAll(venueManagers.findByCompanyIdAndVenueId(id, venueId));
        return view(company(id), username);
    }

    @Transactional(readOnly = true)
    public Overview overview(Long id, String username, Integer days) {
        member(id, username);
        int window = days == null ? 30 : Math.max(1, Math.min(366, days));
        int confirmed = 0; long revenue = 0, unpaid = 0, booked = 0, open = 0, pending = 0;
        List<VenueSummary> list = new ArrayList<>();
        var managed = bookings.managedVenues(username);
        for (CompanyVenue cv : companyVenues.findByCompanyIdOrderByCreatedAtAsc(id)) {
            Venue v = venues.findById(cv.getVenueId()).orElse(null);
            if (v == null) continue;
            var s = stats.stats(v.getId(), username, window);
            long p = managed.stream().filter(x -> x.venueId().equals(v.getId()))
                    .mapToLong(VenueBookingService.ManagedVenue::pendingRequests).sum();
            list.add(new VenueSummary(v.getId(), v.getName(), v.getCity(), p, s.confirmed(), s.occupancyPercent(),
                    s.estimatedRevenueCents(), s.unpaidPastCents(), s.players()));
            confirmed += s.confirmed(); revenue += s.estimatedRevenueCents(); unpaid += s.unpaidPastCents();
            booked += s.bookedMinutes(); open += s.openMinutes(); pending += p;
        }
        Integer occupancy = open <= 0 ? null : (int) Math.min(100, Math.round(booked * 100.0 / open));
        return new Overview(id, window, confirmed, occupancy, revenue, unpaid, pending, list);
    }

    /** Public page: only once Jynlo has checked who the company is, so nobody can pose as a real business. */
    @Transactional(readOnly = true)
    public PublicCompany publicView(Long id) {
        Company c = companies.findById(id).filter(Company::isVerified)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Empresa não encontrada."));
        List<PublicVenue> vs = companyVenues.findByCompanyIdOrderByCreatedAtAsc(id).stream()
                .map(cv -> venues.findById(cv.getVenueId()).orElse(null))
                .filter(v -> v != null && !v.isCatalogHidden() && !v.isAdultsOnly())
                .map(v -> new PublicVenue(v.getId(), v.getName(), v.getCity())).toList();
        return new PublicCompany(c.getId(), c.getName(), c.getKind().name(), c.getDescription(), c.getWebsite(), true, vs);
    }

    /** The verified company a venue belongs to, for a link on the venue page; null otherwise. */
    @Transactional(readOnly = true)
    public PublicVenueCompany companyOfVenue(Long venueId) {
        return companyVenues.findByVenueId(venueId)
                .flatMap(cv -> companies.findById(cv.getCompanyId()))
                .filter(Company::isVerified)
                .map(c -> new PublicVenueCompany(c.getId(), c.getName()))
                .orElse(null);
    }
    public record PublicVenueCompany(Long id, String name) {}

    @Transactional(readOnly = true)
    public List<AdminCompany> adminList() {
        return companies.findAll().stream()
                .sorted(java.util.Comparator.comparing(Company::isVerified).thenComparing(Company::getCreatedAt).reversed())
                .map(c -> new AdminCompany(c.getId(), c.getName(), c.getKind().name(), c.getNif(), c.getCreatedBy(),
                        c.getCreatedAt(), c.isVerified(), companyVenues.findByCompanyIdOrderByCreatedAtAsc(c.getId()).size()))
                .toList();
    }

    @Transactional
    public AdminCompany setVerified(Long id, boolean verified) {
        Company c = company(id);
        c.setVerified(verified);
        companies.save(c);
        return new AdminCompany(c.getId(), c.getName(), c.getKind().name(), c.getNif(), c.getCreatedBy(), c.getCreatedAt(),
                c.isVerified(), companyVenues.findByCompanyIdOrderByCreatedAtAsc(c.getId()).size());
    }

    // ---- helpers ----------------------------------------------------------------------------

    /** A claim made "em nome de" a company was approved: the venue joins that company, if still possible. */
    @org.springframework.context.event.EventListener
    public void claimApproved(VenueBookingService.ClaimApprovedForCompany e) {
        if (members.findByCompanyIdAndUsernameIgnoreCase(e.companyId(), e.username()).isEmpty()) return;
        if (companyVenues.findByVenueId(e.venueId()).isPresent()) return;
        if (companies.findById(e.companyId()).isEmpty()) return;
        CompanyVenue cv = new CompanyVenue();
        cv.setCompanyId(e.companyId());
        cv.setVenueId(e.venueId());
        cv.setCreatedAt(Instant.now());
        companyVenues.save(cv);
        for (CompanyMember m : members.findByCompanyIdOrderByCreatedAtAsc(e.companyId())) grantVenue(e.companyId(), e.venueId(), m.getUsername());
    }

    private void grantVenue(Long companyId, Long venueId, String username) {
        if (venueManagers.existsByVenueIdAndUsernameIgnoreCase(venueId, username)) return;
        VenueManager vm = new VenueManager();
        vm.setVenueId(venueId);
        vm.setUsername(username);
        vm.setCreatedAt(Instant.now());
        vm.setCompanyId(companyId);
        venueManagers.save(vm);
    }

    private CompanyView view(Company c, String username) {
        String myRole = members.findByCompanyIdAndUsernameIgnoreCase(c.getId(), username)
                .map(m -> m.getRole().name()).orElse(null);
        List<MemberView> ms = members.findByCompanyIdOrderByCreatedAtAsc(c.getId()).stream()
                .map(m -> new MemberView(m.getUsername(), m.getRole().name(), m.getCreatedAt())).toList();
        var managed = bookings.managedVenues(username);
        List<VenueView> vs = new ArrayList<>();
        for (CompanyVenue cv : companyVenues.findByCompanyIdOrderByCreatedAtAsc(c.getId())) {
            Venue v = venues.findById(cv.getVenueId()).orElse(null);
            if (v == null) continue;
            var mv = managed.stream().filter(x -> x.venueId().equals(v.getId())).findFirst();
            vs.add(new VenueView(v.getId(), v.getName(), v.getCity(),
                    mv.map(VenueBookingService.ManagedVenue::pendingRequests).orElse(0L),
                    mv.map(VenueBookingService.ManagedVenue::acceptsBookings).orElse(false)));
        }
        return new CompanyView(c.getId(), c.getName(), c.getKind().name(), c.getNif(), c.getDescription(),
                c.getContactEmail(), c.getContactPhone(), c.getWebsite(), c.getBillingAddress(), c.isVerified(),
                myRole, ms, vs);
    }

    private void apply(Company c, CompanyInput in) {
        if (in == null) throw bad("Pedido inválido.");
        String name = clean(in.name(), 120);
        if (name.length() < 2) throw bad("Indica o nome da empresa.");
        c.setName(name);
        c.setKind(parseKind(in.kind()));
        String nif = clean(in.nif(), 20).replace(" ", "");
        if (!nif.isEmpty() && !NIF.matcher(nif).matches()) throw bad("O NIF tem 9 algarismos.");
        c.setNif(nif.isEmpty() ? null : nif);
        c.setDescription(blankToNull(clean(in.description(), 600)));
        String email = clean(in.contactEmail(), 254);
        if (!email.isEmpty() && !EMAIL.matcher(email).matches()) throw bad("Email inválido.");
        c.setContactEmail(blankToNull(email));
        String phone = clean(in.contactPhone(), 20);
        if (!phone.isEmpty() && !PHONE.matcher(phone).matches()) throw bad("Telefone inválido.");
        c.setContactPhone(blankToNull(phone));
        String site = clean(in.website(), 300);
        if (!site.isEmpty() && !site.toLowerCase(Locale.ROOT).matches("^https?://[^\\s]+$")) throw bad("O site tem de começar por https://");
        c.setWebsite(blankToNull(site));
        c.setBillingAddress(blankToNull(clean(in.billingAddress(), 300)));
    }

    private CompanyMember member(Long id, String username) {
        company(id);
        return members.findByCompanyIdAndUsernameIgnoreCase(id, username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Não fazes parte desta empresa."));
    }

    private void requireOwner(Long id, String username) {
        if (member(id, username).getRole() != CompanyMember.Role.OWNER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só os donos da empresa podem fazer isto.");
        }
    }

    private Company company(Long id) {
        return companies.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Empresa não encontrada."));
    }

    private void requireProfile(String username) {
        if (username == null || profiles.findUserByUsernameIgnoreCase(username).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }

    private static CompanyMember.Role parseRole(String role) {
        if ("OWNER".equalsIgnoreCase(role)) return CompanyMember.Role.OWNER;
        return CompanyMember.Role.MANAGER;
    }

    private static Company.Kind parseKind(String kind) {
        if ("COUNCIL".equalsIgnoreCase(kind)) return Company.Kind.COUNCIL;
        if ("CLUB".equalsIgnoreCase(kind)) return Company.Kind.CLUB;
        return Company.Kind.COMPANY;
    }

    private static String clean(String v, int max) {
        if (v == null) return "";
        String s = v.strip().replaceAll("\\p{Cntrl}", " ");
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static String blankToNull(String v) { return v == null || v.isEmpty() ? null : v; }

    private static ResponseStatusException bad(String m) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, m); }
}
