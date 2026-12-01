package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.model.team.SportsTeamMember;
import com.example.desporto24.repository.PrivateGroupMemberRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.session.SessionGuestRequestRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.team.SportsTeamMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Who is in a group conversation (community, game, team, private group), for the header line under its name. */
@Service
@RequiredArgsConstructor
public class ConversationMembersService {
    static final int MAX_LISTED = 300;

    private final InboxSummaryService inbox;
    private final CommunityMemberRepository communityMembers;
    private final SessionParticipantRepository participants;
    private final SessionGuestRequestRepository guests;
    private final SportsTeamMemberRepository teamMembers;
    private final PrivateGroupMemberRepository groupMembers;
    private final ProfileRepository profiles;

    public record Member(String username, String fullName, String profilePicUrl, boolean guest) {}
    public record Members(int total, List<Member> members) {}

    @Transactional(readOnly = true)
    public Members members(String actor, String kind, String id) {
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        long numeric;
        try { numeric = Long.parseLong(id); } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid conversation");
        }
        if (!List.of("community", "session", "team", "private").contains(k))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid conversation");
        try {
            inbox.requireConversationAccess(actor, k, id);
        } catch (RuntimeException denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No access");
        }
        List<Member> list = new ArrayList<>();
        switch (k) {
            case "community" -> communityMembers.findByCommunityIdOrderByJoinedAtAsc(numeric)
                    .forEach(m -> list.add(of(m.getProfile())));
            case "session" -> {
                participants.findBySessionIdAndStateOrderByJoinedAtAsc(numeric, ParticipantState.ACTIVE)
                        .forEach(p -> list.add(of(p.getProfile())));
                guests.findBySessionIdOrderByCreatedAtAsc(numeric).stream()
                        .filter(g -> g.getStatus() == SessionGuestRequest.State.APPROVED)
                        .forEach(g -> list.add(new Member(null, g.getDisplayName(), null, true)));
            }
            case "team" -> teamMembers.findByTeamIdAndStatusOrderByIdAsc(numeric, SportsTeamMember.Status.ACTIVE)
                    .forEach(m -> list.add(of(m.getProfile())));
            default -> groupMembers.findByGroupIdOrderByJoinedAtAsc(numeric).forEach(m ->
                    profiles.findUserByUsernameIgnoreCase(m.getUsername())
                            .ifPresent(p -> list.add(of(p))));
        }
        List<Member> clean = list.stream().filter(m -> m != null).toList();
        return new Members(clean.size(), clean.stream().limit(MAX_LISTED).toList());
    }

    private static Member of(Profile p) {
        if (p == null) return null;
        return new Member(p.getUsername(), p.getFullName(), p.getProfilePicUrl(), false);
    }
}
