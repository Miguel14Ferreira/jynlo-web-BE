package com.example.desporto24.repository.session;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.model.session.SessionParticipant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

@Repository
public interface SessionParticipantRepository extends JpaRepository<SessionParticipant, Long> {

    Optional<SessionParticipant> findBySessionIdAndProfileIdAndState(
            Long sessionId, Long profileId, ParticipantState state);

    Optional<SessionParticipant> findBySessionIdAndProfileId(Long sessionId, Long profileId);

    long countBySessionIdAndState(Long sessionId, ParticipantState state);

    boolean existsBySessionIdAndProfileIdAndState(
            Long sessionId, Long profileId, ParticipantState state);

    List<SessionParticipant> findBySessionIdAndStateOrderByJoinedAtAsc(
            Long sessionId, ParticipantState state);

    /** Same as below, only games in a date window, with the game loaded in the same query (no query per game). */
    @org.springframework.data.jpa.repository.Query("""
            select p from SessionParticipant p join fetch p.session s
            where p.profile.id = :profileId and p.state = :state
              and s.gameDate >= :from and s.gameDate <= :to
            order by p.joinedAt asc
            """)
    List<SessionParticipant> findByProfileAndStateWithGameBetween(
            @org.springframework.data.repository.query.Param("profileId") Long profileId,
            @org.springframework.data.repository.query.Param("state") com.example.desporto24.enumeration.ParticipantState state,
            @org.springframework.data.repository.query.Param("from") java.util.Date from,
            @org.springframework.data.repository.query.Param("to") java.util.Date to);

    List<SessionParticipant> findByProfileIdAndStateOrderByJoinedAtAsc(
            Long profileId, ParticipantState state);

    List<SessionParticipant> findByProfileIdAndAttendanceStatusInOrderByAttendanceRecordedAtDesc(
            Long profileId,
            Collection<AttendanceStatus> attendanceStatuses);

    List<SessionParticipant> findByProfileIdAndAttendanceStatusOrderByAttendanceRecordedAtDesc(
            Long profileId,
            AttendanceStatus attendanceStatus);

    List<SessionParticipant> findBySessionIdAndAttendanceStatusOrderByJoinedAtAsc(
            Long sessionId,
            AttendanceStatus attendanceStatus);

    /** Friends' places in these games, newest first (for "João e mais 2 amigos vão"). */
    @Query("select p from SessionParticipant p join fetch p.profile join fetch p.session where p.session.id in :sessionIds and p.profile.id in :profileIds and p.state = :state order by p.joinedAt desc")
    List<SessionParticipant> findWithProfilesBySessionIdsAndProfileIds(
            @Param("sessionIds") Set<Long> sessionIds,
            @Param("profileIds") Set<Long> profileIds,
            @Param("state") ParticipantState state);

    @Query("select p.session.id from SessionParticipant p where p.session.id in :sessionIds and p.profile.id = :profileId and p.state = :state")
    Set<Long> findSessionIdsByProfileAndState(
            @Param("sessionIds") Set<Long> sessionIds,
            @Param("profileId") Long profileId,
            @Param("state") ParticipantState state);

    @Query("select p.session.id, count(p.id) from SessionParticipant p where p.session.id in :sessionIds and p.state = :state group by p.session.id")
    List<Object[]> countBySessionIdsAndState(@Param("sessionIds") Set<Long> sessionIds, @Param("state") ParticipantState state);

    @Query("""
            select p
            from SessionParticipant p
            join fetch p.session s
            join fetch p.profile pr
            where pr.id in :profileIds
              and p.attendanceStatus = com.example.desporto24.enumeration.AttendanceStatus.ATTENDED
              and p.attendanceRecordedAt is not null
              and p.feedHidden = false
              and (s.privateGame = false or s.privateGame is null)
              and (s.audience = com.example.desporto24.enumeration.SessionAudience.PUBLIC
                   or (s.audience is null and s.community is null))
              and (s.enabled = true or s.enabled is null)
            order by p.attendanceRecordedAt desc
            """)
    List<SessionParticipant> findPublicAttendanceFeed(
            @Param("profileIds") Collection<Long> profileIds,
            Pageable pageable);

    @Query("""
            select p from SessionParticipant p
            join fetch p.session s
            where p.profile.id = :profileId
              and p.attendanceRecordedAt is not null
              and p.attendanceRecordedAt between :from and :to
              and p.attendanceStatus in (
                  com.example.desporto24.enumeration.AttendanceStatus.ATTENDED,
                  com.example.desporto24.enumeration.AttendanceStatus.NO_SHOW,
                  com.example.desporto24.enumeration.AttendanceStatus.LATE_CANCELLED
              )
            order by p.attendanceRecordedAt asc
            """)
    List<SessionParticipant> findReliabilityHistory(
            @Param("profileId") Long profileId,
            @Param("from") java.time.Instant from,
            @Param("to") java.time.Instant to);
}
