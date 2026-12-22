package com.example.desporto24.repository.session;

import com.example.desporto24.model.session.SessionMvpVote;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Optional;

public interface SessionMvpVoteRepository extends JpaRepository<SessionMvpVote, Long> {

    Optional<SessionMvpVote> findBySessionIdAndVoterId(Long sessionId, Long voterId);

    /** Candidate profile id and vote count; «Agora não» rows (no candidate) are left out. */
    @Query("select v.candidate.id, count(v.id) from SessionMvpVote v "
            + "where v.session.id = :sessionId and v.candidate is not null group by v.candidate.id")
    List<Object[]> tally(@Param("sessionId") Long sessionId);

    @Query("select count(v.id) from SessionMvpVote v where v.session.id = :sessionId and v.candidate is not null")
    long countVotes(@Param("sessionId") Long sessionId);

    @Query("select v.session.id from SessionMvpVote v where v.session.id in :sessionIds and v.voter.id = :voterId")
    List<Long> answeredSessionIds(@Param("sessionIds") Collection<Long> sessionIds, @Param("voterId") Long voterId);

    /** Games whose vote window has closed, that got at least one vote and were not settled yet. */
    @Query("select distinct v.session.id from SessionMvpVote v where v.candidate is not null "
            + "and v.session.mvpSettledAt is null and v.session.gameDate <= :closedBefore")
    List<Long> dueForSettlement(@Param("closedBefore") Date closedBefore, Pageable pageable);
}
