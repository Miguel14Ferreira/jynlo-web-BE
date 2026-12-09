package com.example.desporto24.service;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.model.venue.VenueOwnershipClaim;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.venue.VenueOwnershipClaimRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VenueClaimVerificationServiceTest {
    private final VenueOwnershipClaimRepository claims = mock(VenueOwnershipClaimRepository.class);
    private final VenueRepository venues = mock(VenueRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final EmailSender email = mock(EmailSender.class);
    private final VenueClaimVerificationService service = new VenueClaimVerificationService(claims, venues, profiles, email);
    private Venue venue;
    private VenueOwnershipClaim claim;

    @BeforeEach
    void setUp() {
        venue = new Venue();
        venue.setId(7105L);
        venue.setName("Monsaraz Padel Club");
        venue.setContact("Tel. 266 000 000 · Geral@MonsarazPadelClub.pt");
        claim = new VenueOwnershipClaim();
        claim.setId(9L);
        claim.setVenueId(7105L);
        claim.setUsername("nuno");
        claim.setFullName("Nuno Silva");
        claim.setStatus(VenueOwnershipClaim.Status.PENDING);
        claim.setCreatedAt(Instant.now());
        when(venues.findById(7105L)).thenReturn(Optional.of(venue));
        when(claims.save(any(VenueOwnershipClaim.class))).thenAnswer(i -> i.getArgument(0));
        when(claims.findFirstByVenueIdAndUsernameIgnoreCaseAndStatus(7105L, "nuno", VenueOwnershipClaim.Status.PENDING))
                .thenReturn(Optional.of(claim));
    }

    private String sentCode() {
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(email).send(eq("geral@monsarazpadelclub.pt"), anyString(), html.capture());
        Matcher m = Pattern.compile("<b>(\\d{6})</b>").matcher(html.getValue());
        assertTrue(m.find());
        return m.group(1);
    }

    @Test
    void codeGoesOnlyToTheVenuesPublicEmailAndConfirmsTheClaim() {
        service.afterClaim(claim, venue);
        String code = sentCode();
        assertEquals("geral@monsarazpadelclub.pt", claim.getVerifyEmail());
        assertNotEquals(code, claim.getVerifyCodeHash(), "only a hash of the code is kept");

        assertThrows(ResponseStatusException.class, () -> service.verify(7105L, "nuno", "000000".equals(code) ? "111111" : "000000"));
        assertEquals(1, claim.getVerifyAttempts());

        VenueClaimVerificationService.MyVerification ok = service.verify(7105L, "nuno", code);
        assertEquals("VERIFIED", ok.status());
        assertNotNull(claim.getVerifiedAt());
        assertEquals("g•••@monsarazpadelclub.pt", ok.sentTo());
    }

    @Test
    void venueWithoutPublicEmailWaitsForJynloAndTooManyTriesBlock() {
        venue.setContact("266 000 000");
        service.afterClaim(claim, venue);
        verifyNoInteractions(email);
        assertNull(claim.getVerifyEmail());

        when(claims.findById(9L)).thenReturn(Optional.of(claim));
        service.sendCodeTo(9L, "geral@monsarazpadelclub.pt");
        claim.setVerifyAttempts(VenueClaimVerificationService.MAX_ATTEMPTS);
        assertThrows(ResponseStatusException.class, () -> service.verify(7105L, "nuno", sentCode()));
    }

    @Test
    void approvalTellsTheVenuePublicAddress() {
        claim.setVerifyEmail("geral@monsarazpadelclub.pt");
        service.afterApproval(claim, venue);
        verify(email).send(eq("geral@monsarazpadelclub.pt"), contains("Monsaraz Padel Club"), contains("@nuno"));
    }
}
