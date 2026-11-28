package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.CommunityMember;
import com.example.desporto24.model.community.CommunityPlayerBlock;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityPlayerBlockRepository;
import com.example.desporto24.repository.session.SessionGuestRequestRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CommunityPlayerBlockServiceTest {
    private final CommunityPlayerBlockRepository blocks = mock(CommunityPlayerBlockRepository.class);
    private final CommunityMemberRepository members = mock(CommunityMemberRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SessionGuestRequestRepository guests = mock(SessionGuestRequestRepository.class);
    private final CommunityPlayerBlockService service = new CommunityPlayerBlockService(blocks, members, profiles, guests);

    private Profile profile(long id, String username) {
        Profile p = new Profile(); p.setId(id); p.setUsername(username);
        when(profiles.findUserByUsernameIgnoreCase(username)).thenReturn(Optional.of(p));
        when(profiles.findById(id)).thenReturn(Optional.of(p));
        return p;
    }

    @Test
    void adminBlocksAnAccountForAWhileAndTheBlockStopsSignUps() {
        profile(1, "admin");
        profile(2, "faltou");
        when(members.findByCommunityIdAndProfileId(5L, 1L))
                .thenReturn(Optional.of(CommunityMember.builder().role(CommunityRole.ADMIN).build()));
        when(blocks.save(any())).thenAnswer(i -> i.getArgument(0));

        var view = service.block(5L, "admin", new CommunityPlayerBlockService.BlockRequest("faltou", 14));
        assertEquals("faltou", view.username());
        assertNotNull(view.until());

        CommunityPlayerBlock active = new CommunityPlayerBlock();
        active.setBlockedUntil(Instant.now().plusSeconds(3600));
        when(blocks.findByCommunityIdAndProfileId(5L, 2L)).thenReturn(List.of(active));
        assertThrows(AccessDeniedException.class, () -> service.requireAccountAllowed(5L, 2L));

        active.setBlockedUntil(Instant.now().minusSeconds(1));
        assertDoesNotThrow(() -> service.requireAccountAllowed(5L, 2L), "an expired block no longer applies");
    }

    @Test
    void onlyAdminsBlockAndATypedNameMatchingABlockedPlayerIsRefused() {
        profile(1, "membro");
        when(members.findByCommunityIdAndProfileId(5L, 1L))
                .thenReturn(Optional.of(CommunityMember.builder().role(CommunityRole.MEMBER).build()));
        assertThrows(AccessDeniedException.class,
                () -> service.block(5L, "membro", new CommunityPlayerBlockService.BlockRequest("x", null)));

        CommunityPlayerBlock forever = new CommunityPlayerBlock();
        when(blocks.findByCommunityIdAndNormalizedName(5L, "graca")).thenReturn(List.of(forever));
        assertThrows(ResponseStatusException.class, () -> service.requireGuestAllowed(5L, null, "  Graça "));
        assertDoesNotThrow(() -> service.requireGuestAllowed(5L, null, "Tiago"));
    }
}
