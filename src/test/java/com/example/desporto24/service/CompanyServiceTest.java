package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CompanyServiceTest {
    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final CompanyMemberRepository members = mock(CompanyMemberRepository.class);
    private final CompanyVenueRepository companyVenues = mock(CompanyVenueRepository.class);
    private final VenueManagerRepository venueManagers = mock(VenueManagerRepository.class);
    private final VenueRepository venues = mock(VenueRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final VenueBookingService bookings = mock(VenueBookingService.class);
    private final VenueStatsService stats = mock(VenueStatsService.class);
    private final CompanyService service = new CompanyService(companies, members, companyVenues, venueManagers, venues,
            profiles, bookings, stats);
    private Company company;

    @BeforeEach
    void setUp() {
        company = new Company();
        company.setId(7L); company.setName("Padel Group"); company.setCreatedBy("ana"); company.setCreatedAt(Instant.now());
        when(companies.findById(7L)).thenReturn(Optional.of(company));
        when(companies.save(any())).thenAnswer(i -> { Company c = i.getArgument(0); if (c.getId() == null) c.setId(7L); return c; });
        Profile ana = new Profile(); ana.setUsername("ana");
        when(profiles.findUserByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        when(bookings.managedVenues(any())).thenReturn(List.of());
    }

    private CompanyMember member(String u, CompanyMember.Role r) {
        CompanyMember m = new CompanyMember(); m.setCompanyId(7L); m.setUsername(u); m.setRole(r); m.setCreatedAt(Instant.now());
        when(members.findByCompanyIdAndUsernameIgnoreCase(7L, u)).thenReturn(Optional.of(m));
        return m;
    }

    @Test
    void creatorBecomesOwner() {
        service.create("ana", new CompanyService.CompanyInput("Padel Group", "COMPANY", "123456789", null, null, null, null, null));
        ArgumentCaptor<CompanyMember> m = ArgumentCaptor.forClass(CompanyMember.class);
        verify(members).save(m.capture());
        assertThat(m.getValue().getRole()).isEqualTo(CompanyMember.Role.OWNER);
    }

    @Test
    void rejectsBadNif() {
        assertThatThrownBy(() -> service.create("ana", new CompanyService.CompanyInput("Padel Group", null, "12", null, null, null, null, null)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void onlyVenuesYouAlreadyManageCanJoinAndMembersGetAccess() {
        member("ana", CompanyMember.Role.OWNER);
        CompanyMember rui = member("rui", CompanyMember.Role.MANAGER);
        when(members.findByCompanyIdOrderByCreatedAtAsc(7L)).thenReturn(List.of(rui));
        Venue v = new Venue(); v.setId(40L); v.setName("Clube"); 
        when(venues.findById(40L)).thenReturn(Optional.of(v));
        when(venueManagers.existsByVenueIdAndUsernameIgnoreCase(40L, "ana")).thenReturn(false);
        assertThatThrownBy(() -> service.addVenue(7L, "ana", 40L)).isInstanceOf(ResponseStatusException.class);

        when(venueManagers.existsByVenueIdAndUsernameIgnoreCase(40L, "ana")).thenReturn(true);
        when(companyVenues.findByVenueId(40L)).thenReturn(Optional.empty());
        service.addVenue(7L, "ana", 40L);
        ArgumentCaptor<VenueManager> vm = ArgumentCaptor.forClass(VenueManager.class);
        verify(venueManagers).save(vm.capture());
        assertThat(vm.getValue().getUsername()).isEqualTo("rui");
        assertThat(vm.getValue().getCompanyId()).isEqualTo(7L);
    }

    @Test
    void venueOfAnotherCompanyCannotJoin() {
        member("ana", CompanyMember.Role.OWNER);
        Venue v = new Venue(); v.setId(40L);
        when(venues.findById(40L)).thenReturn(Optional.of(v));
        when(venueManagers.existsByVenueIdAndUsernameIgnoreCase(40L, "ana")).thenReturn(true);
        CompanyVenue other = new CompanyVenue(); other.setCompanyId(99L); other.setVenueId(40L);
        when(companyVenues.findByVenueId(40L)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.addVenue(7L, "ana", 40L)).hasMessageContaining("outra empresa");
    }

    @Test
    void lastOwnerCannotLeaveAndRemovingAMemberRemovesOnlyCompanyAccess() {
        member("ana", CompanyMember.Role.OWNER);
        member("rui", CompanyMember.Role.MANAGER);
        when(members.countByCompanyIdAndRole(7L, CompanyMember.Role.OWNER)).thenReturn(1L);
        assertThatThrownBy(() -> service.removeMember(7L, "ana", "ana")).hasMessageContaining("pelo menos um dono");
        VenueManager viaCompany = new VenueManager(); viaCompany.setCompanyId(7L); viaCompany.setUsername("rui");
        when(venueManagers.findByCompanyIdAndUsernameIgnoreCase(7L, "rui")).thenReturn(List.of(viaCompany));
        service.removeMember(7L, "ana", "rui");
        verify(venueManagers).deleteAll(List.of(viaCompany));
    }

    @Test
    void managersCannotChangeTheTeam() {
        member("rui", CompanyMember.Role.MANAGER);
        assertThatThrownBy(() -> service.addMember(7L, "rui", "eva", "MANAGER")).hasMessageContaining("donos");
    }

    @Test
    void publicPageOnlyOnceVerifiedAndRenamingNeedsANewCheck() {
        assertThatThrownBy(() -> service.publicView(7L)).isInstanceOf(ResponseStatusException.class);
        company.setVerified(true);
        when(companyVenues.findByCompanyIdOrderByCreatedAtAsc(7L)).thenReturn(List.of());
        assertThat(service.publicView(7L).name()).isEqualTo("Padel Group");
        member("ana", CompanyMember.Role.OWNER);
        service.update(7L, "ana", new CompanyService.CompanyInput("Outro Nome", null, null, null, null, null, null, null));
        assertThat(company.isVerified()).isFalse();
    }

    @Test
    void approvedClaimInNameOfCompanyAddsVenueAndGivesTeamAccess() {
        member("ana", CompanyMember.Role.OWNER);
        CompanyMember rui = member("rui", CompanyMember.Role.MANAGER);
        when(members.findByCompanyIdOrderByCreatedAtAsc(7L)).thenReturn(List.of(rui));
        when(companyVenues.findByVenueId(30L)).thenReturn(Optional.empty());
        service.claimApproved(new VenueBookingService.ClaimApprovedForCompany(7L, 30L, "ana"));
        ArgumentCaptor<CompanyVenue> cv = ArgumentCaptor.forClass(CompanyVenue.class);
        verify(companyVenues).save(cv.capture());
        assertThat(cv.getValue().getVenueId()).isEqualTo(30L);
        ArgumentCaptor<VenueManager> vm = ArgumentCaptor.forClass(VenueManager.class);
        verify(venueManagers).save(vm.capture());
        assertThat(vm.getValue().getUsername()).isEqualTo("rui");
    }

    @Test
    void approvedClaimSkipsWhenPersonLeftCompanyOrVenueTaken() {
        when(members.findByCompanyIdAndUsernameIgnoreCase(7L, "ana")).thenReturn(Optional.empty());
        service.claimApproved(new VenueBookingService.ClaimApprovedForCompany(7L, 30L, "ana"));
        member("ana", CompanyMember.Role.OWNER);
        when(companyVenues.findByVenueId(30L)).thenReturn(Optional.of(new CompanyVenue()));
        service.claimApproved(new VenueBookingService.ClaimApprovedForCompany(7L, 30L, "ana"));
        verify(companyVenues, never()).save(any());
    }
}
