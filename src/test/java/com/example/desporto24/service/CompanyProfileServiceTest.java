package com.example.desporto24.service;

import com.example.desporto24.model.company.Company;
import com.example.desporto24.model.company.CompanyFollow;
import com.example.desporto24.model.company.CompanyMember;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.company.*;
import com.example.desporto24.repository.venue.VenueRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CompanyProfileServiceTest {
    CompanyRepository companies = mock(CompanyRepository.class);
    CompanyMemberRepository members = mock(CompanyMemberRepository.class);
    CompanyVenueRepository companyVenues = mock(CompanyVenueRepository.class);
    CompanyFollowRepository follows = mock(CompanyFollowRepository.class);
    CompanyPostRepository posts = mock(CompanyPostRepository.class);
    VenueRepository venues = mock(VenueRepository.class);
    ProfileRepository profiles = mock(ProfileRepository.class);
    CompanyProfileService service = new CompanyProfileService(companies, members, companyVenues, follows, posts, venues, profiles);
    Company company = new Company();

    @BeforeEach
    void setUp() {
        company.setId(9L);
        company.setName("Padel Lda");
        company.setVerified(true);
        company.setVisibility(Company.Visibility.PRIVATE);
        when(companies.findById(9L)).thenReturn(Optional.of(company));
        when(companyVenues.findByCompanyIdOrderByCreatedAtAsc(9L)).thenReturn(List.of());
        CompanyMember owner = new CompanyMember();
        owner.setCompanyId(9L); owner.setUsername("ana"); owner.setRole(CompanyMember.Role.OWNER); owner.setCreatedAt(Instant.now());
        when(members.findByCompanyIdOrderByCreatedAtAsc(9L)).thenReturn(List.of(owner));
        when(members.findByCompanyIdAndUsernameIgnoreCase(9L, "ana")).thenReturn(Optional.of(owner));
        when(members.findByCompanyIdAndUsernameIgnoreCase(eq(9L), eq("rui"))).thenReturn(Optional.empty());
        when(profiles.findUserByUsernameIgnoreCase(anyString())).thenReturn(Optional.of(new com.example.desporto24.model.Profile()));
    }

    @Test
    void privateCompanyHidesMembersAndPostsFromStrangersButNotFromMembers() {
        var stranger = service.profile("9", "rui");
        assertTrue(stranger.locked());
        assertNull(stranger.members());
        assertNull(stranger.posts());
        assertEquals("NONE", stranger.relation());
        var owner = service.profile("9", "ana");
        assertFalse(owner.locked());
        assertTrue(owner.canEdit());
        assertEquals(1, owner.members().size());
    }

    @Test
    void followingAPrivateCompanyIsARequestAndAPublicOneIsImmediate() {
        when(follows.findByCompanyIdAndUsernameIgnoreCase(9L, "rui")).thenReturn(Optional.empty());
        assertEquals("REQUESTED", service.follow(9L, "rui"));
        company.setVisibility(Company.Visibility.PUBLIC);
        assertEquals("FOLLOWING", service.follow(9L, "rui"));
        verify(follows, times(2)).save(any(CompanyFollow.class));
    }

    @Test
    void unverifiedCompaniesAreOnlyVisibleToMembers() {
        company.setVerified(false);
        assertThrows(ResponseStatusException.class, () -> service.profile("9", "rui"));
        assertThrows(ResponseStatusException.class, () -> service.profile("9", null));
        assertNotNull(service.profile("9", "ana"));
    }

    @Test
    void handlesAreValidatedAndOnlyOwnersCanPublishSettings() {
        when(companies.findByHandleIgnoreCase(anyString())).thenReturn(Optional.empty());
        assertEquals("padel.lisboa", service.updateSettings(9L, "ana", new CompanyProfileService.ProfileSettings("@Padel.Lisboa", "PUBLIC")).handle());
        assertThrows(ResponseStatusException.class, () -> service.updateSettings(9L, "ana", new CompanyProfileService.ProfileSettings("a!", "PUBLIC")));
        assertThrows(ResponseStatusException.class, () -> service.updateSettings(9L, "rui", new CompanyProfileService.ProfileSettings("padel", "PUBLIC")));
        assertThrows(ResponseStatusException.class, () -> service.publish(9L, "rui", "Olá"));
    }
}
