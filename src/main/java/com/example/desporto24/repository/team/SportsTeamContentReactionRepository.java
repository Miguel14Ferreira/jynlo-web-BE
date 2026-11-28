package com.example.desporto24.repository.team;

import com.example.desporto24.model.team.SportsTeamContentReaction;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SportsTeamContentReactionRepository
        extends JpaRepository<SportsTeamContentReaction,Long> {
    Optional<SportsTeamContentReaction> findByContent_IdAndProfile_Id(Long contentId, Long profileId);
    List<SportsTeamContentReaction> findByContent_IdIn(Collection<Long> ids);
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("delete from SportsTeamContentReaction r where r.content.id in (select c.id from SportsTeamContent c where c.team.id = :teamId)")
    int deleteAllForTeam(@org.springframework.data.repository.query.Param("teamId") Long teamId);
}
