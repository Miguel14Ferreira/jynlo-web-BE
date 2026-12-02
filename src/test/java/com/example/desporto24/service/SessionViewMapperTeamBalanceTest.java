package com.example.desporto24.service;

import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.community.CommunitySeason;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunitySeasonRepository;
import com.example.desporto24.repository.community.CommunityStandingsArchiveRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Balanced and "best vs the rest" teams are only offered when the community has results to rank from. */
class SessionViewMapperTeamBalanceTest {

    private final CommunitySeasonRepository seasons = mock(CommunitySeasonRepository.class);
    private final CommunityRoundEntryRepository entries = mock(CommunityRoundEntryRepository.class);
    private final CommunityStandingsArchiveRepository archives = mock(CommunityStandingsArchiveRepository.class);
    private SessionViewMapper mapper;
    private Session session;

    @BeforeEach
    void setUp() {
        mapper = new SessionViewMapper(mock(SessionParticipantRepository.class),
                mock(SessionWaitlistRepository.class), mock(VenueService.class));
        ReflectionTestUtils.setField(mapper, "seasons", seasons);
        ReflectionTestUtils.setField(mapper, "roundEntries", entries);
        ReflectionTestUtils.setField(mapper, "standingsArchives", archives);
        Community community = new Community();
        community.setId(4L);
        session = new Session();
        session.setSport("Futsal");
        session.setCommunity(community);
    }

    private CommunitySeason season(long id) {
        CommunitySeason season = new CommunitySeason();
        season.setId(id);
        return season;
    }

    @Test
    void newCommunityWithoutResultsOrImportedTableHasNothingToRankFrom() {
        when(seasons.findByCommunityIdAndActiveTrueOrderByCreatedAtDesc(4L)).thenReturn(List.of(season(9L)));
        when(entries.existsByRoundSeasonId(9L)).thenReturn(false);
        when(archives.findFirstByCommunityIdAndEntryTypeOrderByCreatedAtDescIdDesc(4L, "INDIVIDUAL"))
                .thenReturn(Optional.empty());

        assertFalse(mapper.hasRankingData(session));
    }

    @Test
    void seasonResultsAllowRankedTeams() {
        when(seasons.findByCommunityIdAndActiveTrueOrderByCreatedAtDesc(4L)).thenReturn(List.of(season(9L)));
        when(entries.existsByRoundSeasonId(9L)).thenReturn(true);

        assertTrue(mapper.hasRankingData(session));
    }

    @Test
    void gameWithoutCommunityHasNoTable() {
        session.setCommunity(null);

        assertFalse(mapper.hasRankingData(session));
    }
}
