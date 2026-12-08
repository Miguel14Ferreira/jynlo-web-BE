package com.example.desporto24.service.interfaces;

import com.example.desporto24.model.dto.session.CreateSessionRequest;
import com.example.desporto24.model.dto.session.MySessionsResponse;
import com.example.desporto24.model.dto.session.JoinSessionRequest;
import com.example.desporto24.model.dto.session.JoinSessionResponse;
import com.example.desporto24.model.dto.session.SessionDetailResponse;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;
import com.example.desporto24.model.dto.session.SessionSearchCriteria;
import com.example.desporto24.model.dto.session.SessionSummaryResponse;
import com.example.desporto24.model.dto.session.SessionParticipantResponse;
import com.example.desporto24.enumeration.SessionProblemType;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface SessionService {
    SessionDetailResponse create(CreateSessionRequest request, String username);
    SessionDetailResponse create(CreateSessionRequest request, MultipartFile photo, String username);
    SessionDetailResponse getById(Long sessionId, String username);
    SessionPublicPreviewResponse publicPreview(Long sessionId);
    List<SessionSummaryResponse> series(Long sessionId, String username);
    List<SessionSummaryResponse> discover(SessionSearchCriteria criteria);
    List<SessionSummaryResponse> discover(SessionSearchCriteria criteria, String username);
    MySessionsResponse mine(String username);
    List<SessionParticipantResponse> participants(Long sessionId, String username);
    JoinSessionResponse join(Long sessionId, JoinSessionRequest request, String username);
    JoinSessionResponse joinWithGuestToken(Long sessionId, String token, String username);
    /** Accept a recipient-bound, pending direct invitation without exposing private passwords. */
    JoinSessionResponse joinWithInvitation(Long sessionId, Long inviteId, String username);
    SessionDetailResponse updateCapacity(Long sessionId, int maxParticipants, String username);
    SessionDetailResponse updateDetails(Long sessionId, String sport, java.time.Instant gameDate, int maxParticipants,
            int minParticipants, java.math.BigDecimal priceAmount, String city, String address,
            String meetingPointInstructions, String description, String username);

    /** Existing Java callers retain the former signature; preserve the current description. */
    default SessionDetailResponse updateDetails(Long sessionId, String sport, java.time.Instant gameDate, int maxParticipants,
            int minParticipants, java.math.BigDecimal priceAmount, String city, String address,
            String meetingPointInstructions, String username) {
        return updateDetails(sessionId, sport, gameDate, maxParticipants, minParticipants,
                priceAmount, city, address, meetingPointInstructions, null, username);
    }

    SessionDetailResponse updateGoogleMapsUrl(Long sessionId, String mapsUrl, String username);
    SessionDetailResponse updateMeetingPoint(Long sessionId, String instructions, String username);

    SessionDetailResponse updateSkillLevel(Long sessionId, com.example.desporto24.enumeration.SessionSkillLevel skillLevel, String username);
    SessionDetailResponse updateExternalConfirmations(Long sessionId, int externalConfirmed, String username);
    SessionDetailResponse openRegistration(Long sessionId, String username);
    void leave(Long sessionId, String username);
    void cancel(Long sessionId, String username);

    /** Administrators withdraw a game (test or abusive games); the organiser and players are told why. */
    default void withdrawByAdmin(Long sessionId, String admin, String reason) {
        throw new UnsupportedOperationException();
    }
    void complete(Long sessionId, String username);
    void reportDidNotOccur(Long sessionId, String username);
    void reportProblem(Long sessionId, SessionProblemType type, String details, String username);
    void removeParticipant(Long sessionId, Long participantId, String username);
}
