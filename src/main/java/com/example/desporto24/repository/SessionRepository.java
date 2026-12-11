package com.example.desporto24.repository;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Session;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Date;
import java.util.List;

@Repository
@Transactional(readOnly = true)
public interface SessionRepository extends JpaRepository<Session, Long> {

    /** Scheduled call-ups that have just opened and whose members were not told yet. */
    @Query("""
        select s.id from Session s
        where s.registrationOpeningMode = com.example.desporto24.enumeration.RegistrationOpeningMode.SCHEDULED
          and s.registrationOpensAt is not null
          and s.registrationOpensAt <= :now and s.registrationOpensAt > :notBefore
          and s.registrationOpenAnnouncedAt is null
          and s.gameDate > :gameAfter
          and s.status in (com.example.desporto24.enumeration.SessionStatus.OPEN, com.example.desporto24.enumeration.SessionStatus.FULL)
        order by s.registrationOpensAt asc
        """)
    List<Long> findScheduledCallUpsToAnnounce(@Param("now") java.time.Instant now,
                                              @Param("notBefore") java.time.Instant notBefore,
                                              @Param("gameAfter") Date gameAfter,
                                              Pageable page);


    /**
     * Explicit season deletion must retain games and attendance history.
     * Drop only their nullable season FK before deleting the season row.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Transactional
    @Query("update Session s set s.seasonCompetition = null where s.seasonCompetition.id = :seasonId")
    int detachDeletedSeason(@Param("seasonId") Long seasonId);

    /**
     * Only active confirmed attendees of the SAME upcoming
     * session may contact one another. Organizers must also have an ACTIVE\n     * participation row; removed/left attendees never qualify.
     * No friendship is created by this query.
     */
    @Query("""
            select case when count(s.id) > 0 then true else false end
            from Session s
            where s.gameDate > :now
              and s.gameDate <= :contactUntil
              and s.status in (
                  com.example.desporto24.enumeration.SessionStatus.OPEN,
                  com.example.desporto24.enumeration.SessionStatus.FULL)
              and (s.enabled is null or s.enabled = true)
              and exists (
                  select p1.id from SessionParticipant p1
                  where p1.session.id = s.id and p1.profile.id = :firstId
                    and p1.state = com.example.desporto24.enumeration.ParticipantState.ACTIVE)
              and exists (
                  select p2.id from SessionParticipant p2
                  where p2.session.id = s.id and p2.profile.id = :secondId
                    and p2.state = com.example.desporto24.enumeration.ParticipantState.ACTIVE)
            """)
    boolean existsSharedUpcomingContactSession(
            @Param("firstId") Long firstId,
            @Param("secondId") Long secondId,
            @Param("now") Date now,
            @Param("contactUntil") Date contactUntil);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Session s where s.id = :sessionId and " +
           "(s.community.id = :communityId or " +
           "s.seasonCompetition.id in (select season.id from CommunitySeason season " +
           "where season.community.id = :communityId))")
    java.util.Optional<Session> lockForCommunityResult(
            @Param("communityId") Long communityId,
            @Param("sessionId") Long sessionId);

    long countByStatus(SessionStatus status);

    @Query("""
            select count(s) from Session s
            where s.gameDate >= :from and s.status in (
                com.example.desporto24.enumeration.SessionStatus.OPEN,
                com.example.desporto24.enumeration.SessionStatus.FULL)
              and (s.enabled = true or s.enabled is null)
            """)
    long countUpcomingSessions(@Param("from") Date from);

    @Query("""
            select count(s) from Session s
            where s.gameDate >= :from and s.gameDate < :until
              and s.status in (
                  com.example.desporto24.enumeration.SessionStatus.OPEN,
                  com.example.desporto24.enumeration.SessionStatus.FULL)
              and (s.enabled = true or s.enabled is null)
            """)
    long countUpcomingSessionsBetween(@Param("from") Date from, @Param("until") Date until);

    Session findSessionByAddress(String address);
    Session findSessionByGameDate(Date gameDate);
    Session findSessionByUsername(String username);

    @Query("""
            select s
            from Session s
            where s.status in :statuses
              and s.gameDate > :now
              and (s.audience <> com.example.desporto24.enumeration.SessionAudience.COMMUNITY_ONLY
                   or (s.audience is null and s.community is null))
              and (:sport = '' or lower(s.sport) = :sport)
              and (:city = '' or lower(s.city) like concat('%', :city, '%'))
              and (:query = '' or lower(s.city) like concat('%', :query, '%') or lower(s.sport) like concat('%', :query, '%'))
              and (cast(:fromDate as timestamp) is null or s.gameDate >= :fromDate)
              and (cast(:toDate as timestamp) is null or s.gameDate <= :toDate)
              and (cast(:privateGame as boolean) is null or coalesce(s.privateGame, false) = :privateGame)
              and (:freeOnly = false or s.priceAmount is null or s.priceAmount = 0)
              and (cast(:minPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) >= :minPrice)
              and (cast(:maxPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) <= :maxPrice)
            order by s.gameDate asc
            """)
    List<Session> discoverCandidates(
            @Param("statuses") Collection<SessionStatus> statuses,
            @Param("now") Date now,
            @Param("sport") String sport,
            @Param("city") String city,
            @Param("query") String query,
            @Param("fromDate") Date fromDate,
            @Param("toDate") Date toDate,
            @Param("privateGame") Boolean privateGame,
            @Param("freeOnly") boolean freeOnly,
            @Param("minPrice") BigDecimal minPrice,
            @Param("maxPrice") BigDecimal maxPrice);

    @Query(value = """
            select s
            from Session s
            where s.status in :statuses
              and s.gameDate > :now
              and (s.audience <> com.example.desporto24.enumeration.SessionAudience.COMMUNITY_ONLY
                   or (s.audience is null and s.community is null))
              and (:sport = '' or lower(s.sport) = :sport)
              and (:city = '' or lower(s.city) like concat('%', :city, '%'))
              and (:query = '' or lower(s.city) like concat('%', :query, '%') or lower(s.sport) like concat('%', :query, '%'))
              and (cast(:fromDate as timestamp) is null or s.gameDate >= :fromDate)
              and (cast(:toDate as timestamp) is null or s.gameDate <= :toDate)
              and (cast(:privateGame as boolean) is null or coalesce(s.privateGame, false) = :privateGame)
              and (:freeOnly = false or s.priceAmount is null or s.priceAmount = 0)
              and (cast(:minPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) >= :minPrice)
              and (cast(:maxPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) <= :maxPrice)
            order by s.gameDate asc, s.id asc
            """, countQuery = """
            select count(s)
            from Session s
            where s.status in :statuses
              and s.gameDate > :now
              and (s.audience <> com.example.desporto24.enumeration.SessionAudience.COMMUNITY_ONLY
                   or (s.audience is null and s.community is null))
              and (:sport = '' or lower(s.sport) = :sport)
              and (:city = '' or lower(s.city) like concat('%', :city, '%'))
              and (:query = '' or lower(s.city) like concat('%', :query, '%') or lower(s.sport) like concat('%', :query, '%'))
              and (cast(:fromDate as timestamp) is null or s.gameDate >= :fromDate)
              and (cast(:toDate as timestamp) is null or s.gameDate <= :toDate)
              and (cast(:privateGame as boolean) is null or coalesce(s.privateGame, false) = :privateGame)
              and (:freeOnly = false or s.priceAmount is null or s.priceAmount = 0)
              and (cast(:minPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) >= :minPrice)
              and (cast(:maxPrice as BigDecimal) is null or coalesce(s.priceAmount, 0) <= :maxPrice)
            """)
    org.springframework.data.domain.Page<Session> discoverCandidatesPage(
            @Param("statuses") Collection<SessionStatus> statuses,
            @Param("now") Date now,
            @Param("sport") String sport,
            @Param("city") String city,
            @Param("query") String query,
            @Param("fromDate") Date fromDate,
            @Param("toDate") Date toDate,
            @Param("privateGame") Boolean privateGame,
            @Param("freeOnly") boolean freeOnly,
            @Param("minPrice") BigDecimal minPrice,
            @Param("maxPrice") BigDecimal maxPrice,
            Pageable pageable);

    List<Session> findByProfileIdOrderByGameDateAsc(Long profileId);
    long countByProfileId(Long profileId);

    List<Session> findByCommunityIdOrderByGameDateDesc(Long communityId);
    List<Session> findByRecurrenceSeriesIdOrderByGameDateAsc(String recurrenceSeriesId);

    @Query("""
            select s
            from Session s
            where s.profile.id in :profileIds
              and (s.privateGame = false or s.privateGame is null)
              and (s.audience = com.example.desporto24.enumeration.SessionAudience.PUBLIC
                   or (s.audience is null and s.community is null))
              and (s.enabled = true or s.enabled is null)
              and s.gameDate > :now
              and (s.status is null
                   or s.status = com.example.desporto24.enumeration.SessionStatus.OPEN
                   or s.status = com.example.desporto24.enumeration.SessionStatus.FULL)
            order by s.created_at desc
            """)
    List<Session> findPublicFeedSessions(
            @Param("profileIds") Collection<Long> profileIds,
            @Param("now") Date now,
            Pageable pageable);

    @Query("""
            select s
            from Session s
            where (s.privateGame = false or s.privateGame is null)
              and (s.audience = com.example.desporto24.enumeration.SessionAudience.PUBLIC
                   or (s.audience is null and s.community is null))
              and (s.enabled = true or s.enabled is null)
              and s.gameDate > :now
              and (s.status is null
                   or s.status = com.example.desporto24.enumeration.SessionStatus.OPEN
                   or s.status = com.example.desporto24.enumeration.SessionStatus.FULL)
            order by s.created_at desc
            """)
    List<Session> findRecentPublicFeedSessions(@Param("now") Date now, Pageable pageable);

    // Only recent, unfinished games need a post-game reminder.
    @Query("""
            select s.id
            from Session s
            where s.profile.username = :username
              and s.gameDate <= :cutoff
              and s.gameDate >= :since
              and s.postGameReviewReminderSentAt is null
              and s.status in (
                  com.example.desporto24.enumeration.SessionStatus.OPEN,
                  com.example.desporto24.enumeration.SessionStatus.FULL)
            order by s.gameDate desc
            """)
    List<Long> findSessionsAwaitingPostGameReview(
            @Param("username") String username,
            @Param("cutoff") Date cutoff,
            @Param("since") Date since,
            Pageable pageable);

    /**
     * Only new, explicitly configured sessions are automatically checked.
     * Filter underfilled games in SQL so completed-ready sessions never starve
     * the next batch. Lock and recheck before changing a row.
     */
    @Query("""
            select s.id from Session s
            where s.minParticipants is not null
              and s.gameDate <= :cutoff
              and s.gameDate >= :since
              and s.status in (
                com.example.desporto24.enumeration.SessionStatus.OPEN,
                com.example.desporto24.enumeration.SessionStatus.FULL)
              and s.minParticipants > coalesce(s.externalConfirmedParticipants, 0)
                + (select count(p) from SessionParticipant p
                   where p.session.id = s.id
                     and p.state = com.example.desporto24.enumeration.ParticipantState.ACTIVE)
            order by s.gameDate asc, s.id asc
            """)
    List<Long> findDueUnderMinimum(@Param("since") Date since, @Param("cutoff") Date cutoff, Pageable pageable);

    /** Upcoming open/full sessions inside the reminder window that were not reminded yet. */
    @Query("""
            select s.id from Session s
            where s.preGameReminderSentAt is null
              and s.gameDate > :from and s.gameDate <= :to
              and s.status in (
                com.example.desporto24.enumeration.SessionStatus.OPEN,
                com.example.desporto24.enumeration.SessionStatus.FULL)
            order by s.gameDate asc, s.id asc
            """)
    List<Long> findDueForPreGameReminder(@Param("from") Date from, @Param("to") Date to, Pageable pageable);

    /** Recently created sessions not yet considered for "new game near you" alerts. */
    @Query("""
            select s.id from Session s
            where s.nearbyAlertsProcessedAt is null
              and s.created_at > :createdAfter
            order by s.id asc
            """)
    List<Long> findDueForNearbyAlerts(@Param("createdAfter") Date createdAfter, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Session s where s.id = :id")
    java.util.Optional<Session> findByIdForUpdate(@Param("id") Long id);

    /** The organiser's previous game in the same community (for unpaid reminders). */
    java.util.Optional<Session> findFirstByCommunity_IdAndProfile_IdAndGameDateBeforeOrderByGameDateDesc(
            Long communityId, Long profileId, Date before);

    /** Games created on Jynlo at one venue within a window (venue statistics). */
    @org.springframework.data.jpa.repository.Query(
            "select count(s) from Session s where s.venue.id = :venueId and s.gameDate >= :from and s.gameDate < :to")
    long countAtVenueBetween(@org.springframework.data.repository.query.Param("venueId") Long venueId,
                             @org.springframework.data.repository.query.Param("from") java.util.Date from,
                             @org.springframework.data.repository.query.Param("to") java.util.Date to);

    /** Games created by the store reviewers' test accounts (Google/Apple robots). */
    @org.springframework.data.jpa.repository.Query("select s.id from Session s where s.profile.reviewAccount = true")
    java.util.List<Long> findIdsCreatedByReviewAccounts();
}
