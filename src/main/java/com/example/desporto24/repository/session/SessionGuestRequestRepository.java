package com.example.desporto24.repository.session;

import com.example.desporto24.model.session.SessionGuestRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface SessionGuestRequestRepository extends JpaRepository<SessionGuestRequest,Long> {
    Optional<SessionGuestRequest> findBySessionIdAndNormalizedName(Long sessionId,String normalizedName);
    Optional<SessionGuestRequest> findBySessionIdAndReceiptHash(Long sessionId,String receiptHash);
    List<SessionGuestRequest> findBySessionIdOrderByCreatedAtAsc(Long sessionId);
    /** Guests without an account whose time to pay ran out (games paid in the app). */
    List<SessionGuestRequest> findTop50ByStatusAndPayByBeforeAndPaidConfirmedAtIsNullAndLinkedProfileIsNull(
            SessionGuestRequest.State status, java.time.Instant before);
    List<SessionGuestRequest> findBySessionIdAndStatusOrderByCreatedAtAsc(
        Long sessionId,SessionGuestRequest.State status);
    long countBySessionIdAndStatus(Long sessionId,SessionGuestRequest.State status);

    /** Games this roster player confirmed as a guest (any session, not cancelled). */
    @org.springframework.data.jpa.repository.Query("""
            select count(distinct g.session.id) from SessionGuestRequest g
             where g.communityPlayer.id = :playerId
               and g.status in (com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED,
                                com.example.desporto24.model.session.SessionGuestRequest.State.LINKED)
            """)
    long countGuestGamesForPlayer(@org.springframework.data.repository.query.Param("playerId") Long playerId);

    /** Games a free-typed guest name confirmed with the same organiser. */
    @org.springframework.data.jpa.repository.Query("""
            select count(distinct g.session.id) from SessionGuestRequest g
             where g.communityPlayer is null and g.normalizedName = :name and g.session.profile.id = :organiserId
               and g.status in (com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED,
                                com.example.desporto24.model.session.SessionGuestRequest.State.LINKED)
            """)
    long countGuestGamesForName(@org.springframework.data.repository.query.Param("organiserId") Long organiserId,
                                @org.springframework.data.repository.query.Param("name") String normalizedName);
}
