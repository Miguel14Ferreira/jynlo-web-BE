package com.example.desporto24.service;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.model.venue.VenueOwnershipClaim;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.venue.VenueOwnershipClaimRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Proof that whoever asks to run a venue really belongs to it, before Jynlo approves its first manager.
 * Like Google and Yelp: a code goes to the venue's PUBLIC contact, never to an address the person types.
 * Jynlo has the last word, and the venue is told once someone starts managing it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VenueClaimVerificationService {
    static final Duration CODE_LIFETIME = Duration.ofDays(7);
    static final Duration RESEND_GAP = Duration.ofMinutes(10);
    static final int MAX_ATTEMPTS = 5;
    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final VenueOwnershipClaimRepository claims;
    private final VenueRepository venues;
    private final ProfileRepository profiles;
    private final EmailSender email;

    /** What the person sees about their own request. The address is shown masked. */
    public record MyVerification(Long claimId, String status, String sentTo, Instant sentAt, Instant verifiedAt) {}

    /** Everything Jynlo looks at before approving a venue's first manager. */
    public record ClaimCheck(Long claimId, Long venueId, String venueName, String venueCity, String username,
                             String fullName, String roleType, String roleDescription, String contactPhone,
                             String certidaoCode, String venueContact, String venueWebsite, String publicEmail,
                             String codeSentTo, Instant codeSentAt, Instant verifiedAt, Instant accountCreatedAt,
                             Instant createdAt) {}

    /** The first email address in the venue's public contact, if it has one. */
    static Optional<String> publicEmail(Venue venue) {
        if (venue == null || venue.getContact() == null) return Optional.empty();
        Matcher m = EMAIL.matcher(venue.getContact());
        return m.find() ? Optional.of(m.group().toLowerCase(Locale.ROOT)) : Optional.empty();
    }

    static String mask(String address) {
        if (address == null) return null;
        int at = address.indexOf('@');
        if (at <= 1) return address;
        return address.charAt(0) + "•••" + address.substring(at);
    }

    static String hash(Long claimId, String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((claimId + ":" + code.strip()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Right after a request: sends the code by itself when the venue has a public email on Jynlo. */
    @Transactional
    public void afterClaim(VenueOwnershipClaim claim, Venue venue) {
        publicEmail(venue).ifPresent(address -> {
            try {
                sendCode(claim, venue, address);
            } catch (RuntimeException e) {
                log.warn("Could not send the venue claim code for claim {}", claim.getId(), e);
            }
        });
    }

    /** Jynlo sends the code to a public address it found itself (the venue's site, Google). */
    @Transactional
    public ClaimCheck sendCodeTo(Long claimId, String address) {
        VenueOwnershipClaim claim = pending(claimId);
        String clean = address == null ? "" : address.strip().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(clean).matches()) throw bad("Indica um email válido.");
        Venue venue = venue(claim.getVenueId());
        sendCode(claim, venue, clean);
        return check(claim);
    }

    /** The person asks for the code again, to the same public address, at most every 10 minutes. */
    @Transactional
    public MyVerification resend(Long venueId, String username) {
        VenueOwnershipClaim claim = mine(venueId, username);
        if (claim.getVerifiedAt() != null) return view(claim);
        if (claim.getVerifyEmail() == null) {
            throw bad("Este recinto não tem um email público na Jynlo. A equipa da Jynlo vai contactar o recinto para confirmar.");
        }
        if (claim.getVerifySentAt() != null && claim.getVerifySentAt().plus(RESEND_GAP).isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Já enviámos um código há pouco. Espera uns minutos.");
        }
        sendCode(claim, venue(venueId), claim.getVerifyEmail());
        return view(claim);
    }

    @Transactional
    public MyVerification verify(Long venueId, String username, String code) {
        VenueOwnershipClaim claim = mine(venueId, username);
        if (claim.getVerifiedAt() != null) return view(claim);
        if (claim.getVerifyCodeHash() == null) throw bad("Ainda não foi enviado nenhum código para este pedido.");
        if (claim.getVerifySentAt() == null || claim.getVerifySentAt().plus(CODE_LIFETIME).isBefore(Instant.now())) {
            throw bad("O código expirou. Pede um novo.");
        }
        int attempts = claim.getVerifyAttempts() == null ? 0 : claim.getVerifyAttempts();
        if (attempts >= MAX_ATTEMPTS) throw bad("Demasiadas tentativas. Pede um novo código.");
        String typed = code == null ? "" : code.replaceAll("\\s", "");
        if (!hash(claim.getId(), typed).equals(claim.getVerifyCodeHash())) {
            claim.setVerifyAttempts(attempts + 1);
            claims.save(claim);
            throw bad("Código errado. Confirma o código que chegou ao email do recinto.");
        }
        claim.setVerifiedAt(Instant.now());
        claim.setVerifyCodeHash(null);
        claims.save(claim);
        return view(claim);
    }

    @Transactional(readOnly = true)
    public MyVerification status(Long venueId, String username) {
        return claims.findFirstByVenueIdAndUsernameIgnoreCaseOrderByCreatedAtDesc(venueId, username)
                .map(this::view).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<ClaimCheck> checks(List<Long> claimIds) {
        return claims.findAllById(claimIds).stream().map(this::check).toList();
    }

    /** Once approved, the venue's public address hears who now manages it, so a wrong approval is caught. */
    public void afterApproval(VenueOwnershipClaim claim, Venue venue) {
        String to = claim.getVerifyEmail() != null ? claim.getVerifyEmail() : publicEmail(venue).orElse(null);
        if (to == null) return;
        String who = (claim.getFullName() == null ? "" : escape(claim.getFullName()) + " ") + "(@" + escape(claim.getUsername()) + ")";
        try {
            email.send(to, "Nova pessoa a gerir " + venue.getName() + " na Jynlo",
                    "<p>Olá,</p><p>" + who + " passou a gerir <b>" + escape(venue.getName())
                            + "</b> na Jynlo: reservas, campos, horários e pagamentos.</p>"
                            + "<p>Se esta pessoa não está autorizada pelo recinto, responda a este email ou escreva para "
                            + "geral@jynlosports.com e retiramos o acesso de imediato.</p><p>Jynlo</p>");
        } catch (RuntimeException e) {
            log.warn("Could not send the venue manager notice for claim {}", claim.getId(), e);
        }
    }

    // ---- internals ----------------------------------------------------------------------

    private void sendCode(VenueOwnershipClaim claim, Venue venue, String address) {
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        String who = (claim.getFullName() == null ? "" : escape(claim.getFullName()) + " ") + "(@" + escape(claim.getUsername()) + ")";
        email.send(address, "Código para gerir " + venue.getName() + " na Jynlo",
                "<p>Olá,</p><p>" + who + " pediu para gerir <b>" + escape(venue.getName())
                        + "</b> na Jynlo e indicou que faz parte do recinto.</p>"
                        + "<p>Se é verdade, o código de confirmação é:</p><p style=\"font-size:24px;letter-spacing:4px\"><b>"
                        + code + "</b></p><p>A pessoa escreve-o na Jynlo, no pedido de gestão. É válido durante 7 dias.</p>"
                        + "<p>Se não reconhece este pedido, não passe o código a ninguém e avise-nos em geral@jynlosports.com.</p><p>Jynlo</p>");
        claim.setVerifyEmail(address);
        claim.setVerifyCodeHash(hash(claim.getId(), code));
        claim.setVerifySentAt(Instant.now());
        claim.setVerifyAttempts(0);
        claims.save(claim);
    }

    private MyVerification view(VenueOwnershipClaim c) {
        String status = c.getVerifiedAt() != null ? "VERIFIED" : c.getVerifyEmail() != null ? "CODE_SENT" : "WAITING_FOR_JYNLO";
        return new MyVerification(c.getId(), status, mask(c.getVerifyEmail()), c.getVerifySentAt(), c.getVerifiedAt());
    }

    private ClaimCheck check(VenueOwnershipClaim c) {
        Venue v = venues.findById(c.getVenueId()).orElse(null);
        Instant joined = profiles.findUserByUsernameIgnoreCase(c.getUsername())
                .map(Profile::getJoinDate).map(java.util.Date::toInstant).orElse(null);
        return new ClaimCheck(c.getId(), c.getVenueId(), v == null ? null : v.getName(), v == null ? null : v.getCity(),
                c.getUsername(), c.getFullName(), c.getRoleType(), c.getRoleDescription(), c.getContactPhone(),
                c.getCertidaoCode(), v == null ? null : v.getContact(), v == null ? null : v.getWebsite(),
                publicEmail(v).orElse(null), c.getVerifyEmail(), c.getVerifySentAt(), c.getVerifiedAt(), joined,
                c.getCreatedAt());
    }

    private VenueOwnershipClaim pending(Long claimId) {
        VenueOwnershipClaim claim = claims.findById(claimId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido não encontrado"));
        if (claim.getStatus() != VenueOwnershipClaim.Status.PENDING) throw bad("Este pedido já foi decidido.");
        return claim;
    }

    private VenueOwnershipClaim mine(Long venueId, String username) {
        return claims.findFirstByVenueIdAndUsernameIgnoreCaseAndStatus(venueId, username, VenueOwnershipClaim.Status.PENDING)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Não tens nenhum pedido à espera para este recinto."));
    }

    private Venue venue(Long id) {
        return venues.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recinto não encontrado"));
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
