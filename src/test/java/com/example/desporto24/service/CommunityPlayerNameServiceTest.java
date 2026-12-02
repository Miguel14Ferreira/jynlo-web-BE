package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.*;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CommunityPlayerNameServiceTest {
    @Mock ProfileRepository profiles;
    @Mock CommunityMemberRepository members;
    @Mock CommunityRepository communities;
    @Mock CommunityPlayerRepository players;
    @Mock CommunityHistoricalPlayerLinkRepository links;
    @Mock CommunityPlayerRenameRepository renames;
    @InjectMocks CommunityPlayerNameService service;

    Community community;
    Profile carlos;
    CommunityPlayer mestre, esteves;

    @BeforeEach
    void setUp() {
        community = Community.builder().id(1L).name("CNG").build();
        carlos = new Profile(); carlos.setId(10L); carlos.setUsername("carlos");
        mestre = CommunityPlayer.builder().id(100L).community(community).displayName("Mestre").normalizedName("mestre").build();
        esteves = CommunityPlayer.builder().id(101L).community(community).displayName("Esteves").normalizedName("esteves").build();
        when(profiles.findUserByUsernameIgnoreCase("carlos")).thenReturn(Optional.of(carlos));
        when(communities.findById(1L)).thenReturn(Optional.of(community));
        when(players.findByIdForUpdate(100L)).thenReturn(Optional.of(mestre));
        when(players.findByIdForUpdate(101L)).thenReturn(Optional.of(esteves));
        when(players.findByCommunityIdOrderByDisplayNameAsc(1L)).thenReturn(List.of(esteves, mestre));
        when(players.findByCommunityIdAndProfileId(1L, 10L)).thenReturn(Optional.empty());
        when(players.findByCommunityIdAndNormalizedName(any(), any())).thenReturn(Optional.empty());
        when(links.findByCommunityIdAndProfileIdAndStatus(1L, 10L, "ACCEPTED")).thenReturn(List.of(
                CommunityHistoricalPlayerLink.builder().id(7L).player(mestre).profile(carlos).status("ACCEPTED").build()));
        role(CommunityRole.MEMBER);
    }

    void role(CommunityRole role) {
        when(members.findByCommunityIdAndProfileId(1L, 10L))
                .thenReturn(Optional.of(CommunityMember.builder().role(role).build()));
    }

    @Test
    void linkedPlayerRenamesOwnNameAndTheChangeIsRecorded() {
        var result = service.rename(1L, 100L, "carlos", "  Carlos   Mestre ");
        assertEquals("Carlos Mestre", result.name());
        assertEquals("Carlos Mestre", mestre.getDisplayName());
        assertEquals("carlos mestre", mestre.getNormalizedName());
        var captor = ArgumentCaptor.forClass(CommunityPlayerRename.class);
        verify(renames).save(captor.capture());
        assertEquals("Mestre", captor.getValue().getOldName());
        assertFalse(captor.getValue().isByAdmin());
    }

    @Test
    void playerCannotRenameSomeoneElse() {
        var e = assertThrows(ResponseStatusException.class, () -> service.rename(1L, 101L, "carlos", "X"));
        assertEquals(403, e.getStatusCode().value());
        assertEquals("Esteves", esteves.getDisplayName());
    }

    @Test
    void adminsCanTurnPlayerRenamingOff() {
        community.setPlayersCanRename(false);
        var e = assertThrows(ResponseStatusException.class, () -> service.rename(1L, 100L, "carlos", "Carlos"));
        assertEquals(403, e.getStatusCode().value());
        verify(renames, never()).save(any());
    }

    @Test
    void adminRenamesAnyNameEvenWhenPlayersCannot() {
        role(CommunityRole.ADMIN);
        community.setPlayersCanRename(false);
        service.rename(1L, 101L, "carlos", "Bruno Esteves");
        assertEquals("Bruno Esteves", esteves.getDisplayName());
        var captor = ArgumentCaptor.forClass(CommunityPlayerRename.class);
        verify(renames).save(captor.capture());
        assertTrue(captor.getValue().isByAdmin());
    }

    @Test
    void twoPlayersCannotShareANameIgnoringAccentsAndCase() {
        var e = assertThrows(ResponseStatusException.class, () -> service.rename(1L, 100L, "carlos", "ÉSTEVES"));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("Mestre", mestre.getDisplayName());
    }

    @Test
    void emptyOrTooLongNamesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.rename(1L, 100L, "carlos", "   "));
        assertThrows(IllegalArgumentException.class, () -> service.rename(1L, 100L, "carlos", "x".repeat(41)));
    }

    @Test
    void settingsListOnlyTheCallersOwnNames() {
        var s = service.settings(1L, "carlos");
        assertTrue(s.playersCanRename());
        assertFalse(s.canManage());
        assertEquals(List.of(new CommunityPlayerNameService.MyName(100L, "Mestre", true, 7L)), s.mine());
    }

    @Test
    void onlyAdminsChangeTheSetting() {
        assertThrows(ResponseStatusException.class, () -> service.update(1L, "carlos", false));
        assertTrue(community.isPlayersCanRename());
    }

    @Test
    void onlyAdminsListEveryTableName() {
        assertThrows(ResponseStatusException.class, () -> service.all(1L, "carlos"));
        role(CommunityRole.OWNER);
        assertEquals(2, service.all(1L, "carlos").size());
    }

    @Test
    void memberWithoutATableNameChoosesOneAndItIsLinkedToTheirAccount() {
        when(links.findByCommunityIdAndProfileIdAndStatus(1L, 10L, "ACCEPTED")).thenReturn(List.of());
        when(players.save(any())).thenAnswer(i -> { CommunityPlayer p = i.getArgument(0); p.setId(200L); return p; });
        when(links.findByCommunityIdAndPlayerId(1L, 200L)).thenReturn(Optional.empty());
        when(links.save(any())).thenAnswer(i -> { CommunityHistoricalPlayerLink l = i.getArgument(0); l.setId(9L); return l; });

        var result = service.setMine(1L, "carlos", " Miguel   F ");

        assertEquals("Miguel F", result.name());
        var link = ArgumentCaptor.forClass(CommunityHistoricalPlayerLink.class);
        verify(links).save(link.capture());
        assertEquals("ACCEPTED", link.getValue().getStatus());
        assertSame(carlos, link.getValue().getProfile());
        assertEquals("Miguel F", link.getValue().getPlayer().getDisplayName());
        assertEquals("miguel f", link.getValue().getPlayer().getNormalizedName());
    }

    @Test
    void chosenNameCannotTakeSomeoneElsesTableName() {
        when(links.findByCommunityIdAndProfileIdAndStatus(1L, 10L, "ACCEPTED")).thenReturn(List.of());

        var e = assertThrows(ResponseStatusException.class, () -> service.setMine(1L, "carlos", "estéves"));

        assertEquals(409, e.getStatusCode().value());
        verify(players, never()).save(any());
    }

    @Test
    void memberWhoAlreadyHasANameRenamesIt() {
        var result = service.setMine(1L, "carlos", "Carlos M");

        assertEquals("Carlos M", result.name());
        assertEquals("Carlos M", mestre.getDisplayName());
    }
}
