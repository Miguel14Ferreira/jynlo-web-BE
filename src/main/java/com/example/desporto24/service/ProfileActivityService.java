package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.profile.ProfileActivityResponse;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.temporal.WeekFields;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.example.desporto24.constant.UserImplConstant.NO_USER_FOUND_BY_USERNAME;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProfileActivityService {

    private final ProfileRepository profileRepository;
    private final SessionRepository sessionRepository;
    private final SessionParticipantRepository participantRepository;
    private final CommunityMemberRepository communityMemberRepository;

    public ProfileActivityResponse activity(String username) {
        Profile profile = profileRepository.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        // Same rule as the profile's games list: unmarked attendance counts as played (it is optional).
        List<Session> attended = ProfileGamesService.playedSessions(profile.getId(), participantRepository, java.time.Instant.now());

        Set<String> sports = new HashSet<>();
        Set<Long> people = new HashSet<>();
        Set<String> activeWeeks = new HashSet<>();
        Set<java.time.LocalDate> playedWeekStarts = new HashSet<>();

        for (Session session : attended) {

            if (session.getSport() != null && !session.getSport().isBlank()) {
                sports.add(session.getSport().trim().toLowerCase(Locale.ROOT));
            }

            if (session.getGameDate() != null) {
                var localDate = session.getGameDate().toInstant()
                        .atZone(java.time.ZoneId.of("Europe/Lisbon"))
                        .toLocalDate();
                playedWeekStarts.add(weekStart(localDate));
                var weekFields = WeekFields.ISO;
                activeWeeks.add(
                        localDate.get(weekFields.weekBasedYear())
                                + "-"
                                + localDate.get(weekFields.weekOfWeekBasedYear())
                );
            }

            participantRepository
                    .findBySessionIdAndStateOrderByJoinedAtAsc(
                            session.getId(),
                            com.example.desporto24.enumeration.ParticipantState.ACTIVE
                    )
                    .stream()
                    .filter(other -> other.getAttendanceStatus() != AttendanceStatus.NO_SHOW
                            && other.getAttendanceStatus() != AttendanceStatus.LATE_CANCELLED)
                    .map(SessionParticipant::getProfile)
                    .filter(other -> other != null && !other.getId().equals(profile.getId()))
                    .map(Profile::getId)
                    .forEach(people::add);
        }

        List<Session> createdSessions =
                sessionRepository.findByProfileIdOrderByGameDateAsc(profile.getId());

        int mobilized = 0;
        for (Session session : createdSessions) {
            mobilized += (int) participantRepository
                    .findBySessionIdAndAttendanceStatusOrderByJoinedAtAsc(
                            session.getId(),
                            AttendanceStatus.ATTENDED
                    )
                    .stream()
                    .map(SessionParticipant::getProfile)
                    .filter(other -> other != null && !other.getId().equals(profile.getId()))
                    .count();
        }

        long eventsCreated = sessionRepository.countByProfileId(profile.getId());
        long communitiesJoined = communityMemberRepository.countByProfileId(profile.getId());

        LinkedHashSet<String> achievements = new LinkedHashSet<>();
        if (!attended.isEmpty()) achievements.add("FIRST_ACTIVITY");
        if (attended.size() >= 10) achievements.add("TEN_ACTIVITIES");
        if (sports.size() >= 5) achievements.add("EXPLORER");
        if (eventsCreated > 0) achievements.add("ORGANIZER");
        if (mobilized >= 10) achievements.add("COMMUNITY_BUILDER");
        if (activeWeeks.size() >= 3) achievements.add("REGULAR");
        java.time.LocalDate today = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Lisbon"));
        int streak = weeklyStreak(playedWeekStarts, today);
        int best = bestWeeklyStreak(playedWeekStarts);
        if (best >= 4) achievements.add("STREAK_4");

        return new ProfileActivityResponse(
                attended.size(),
                people.size(),
                sports.size(),
                eventsCreated,
                mobilized,
                communitiesJoined,
                List.copyOf(achievements),
                streak,
                best,
                playedWeekStarts.contains(weekStart(today))
        );
    }

    static java.time.LocalDate weekStart(java.time.LocalDate day) {
        return day.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
    }

    /**
     * Weeks in a row with a game, ending this week; a week not played yet does not break the run
     * until it is over, so the count starts from last week when this one is still empty.
     */
    static int weeklyStreak(Set<java.time.LocalDate> playedWeekStarts, java.time.LocalDate today) {
        java.time.LocalDate week = weekStart(today);
        if (!playedWeekStarts.contains(week)) week = week.minusWeeks(1);
        int streak = 0;
        while (playedWeekStarts.contains(week)) {
            streak++;
            week = week.minusWeeks(1);
        }
        return streak;
    }

    static int bestWeeklyStreak(Set<java.time.LocalDate> playedWeekStarts) {
        int best = 0;
        for (java.time.LocalDate week : playedWeekStarts) {
            if (playedWeekStarts.contains(week.minusWeeks(1))) continue;
            int run = 0;
            java.time.LocalDate cursor = week;
            while (playedWeekStarts.contains(cursor)) { run++; cursor = cursor.plusWeeks(1); }
            best = Math.max(best, run);
        }
        return best;
    }
}
