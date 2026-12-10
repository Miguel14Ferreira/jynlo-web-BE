package com.example.desporto24.service;

import com.example.desporto24.model.venue.VenueBookingRequest;
import com.example.desporto24.model.venue.VenueCourt;
import com.example.desporto24.model.venue.VenueOpeningHours;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.venue.VenueBookingRequestRepository;
import com.example.desporto24.repository.venue.VenueCourtRepository;
import com.example.desporto24.repository.venue.VenueOpeningHoursRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Venue statistics for its managers: counts only, never player identities.
 * Occupancy = confirmed booked minutes / open minutes of the active courts in the window.
 */
@Service
@RequiredArgsConstructor
public class VenueStatsService {
    static final ZoneId ZONE = ZoneId.of("Europe/Lisbon");

    private final VenueBookingService access;
    private final VenueBookingRequestRepository bookings;
    private final VenueCourtRepository courts;
    private final VenueOpeningHoursRepository hours;
    private final SessionRepository sessions;

    public record CourtStats(Long courtId, String name, String sport, int confirmed,
                             long bookedMinutes, long openMinutes, Integer occupancyPercent) {}

    public record VenueStats(Long venueId, int days, Instant from, Instant to,
                             int requested, int confirmed, int declined, int cancelled, int pending,
                             long bookedMinutes, long openMinutes, Integer occupancyPercent,
                             long estimatedRevenueCents, int paidConfirmed,
                             int players, int returningPlayers, long games,
                             List<CourtStats> courts, int[] confirmedByWeekday, int[] confirmedByHour) {}

    @Transactional(readOnly = true)
    public VenueStats stats(Long venueId, String username, Integer requestedDays) {
        access.requireManagerOrAdminAccess(venueId, username);
        int days = requestedDays == null ? 30 : Math.max(1, Math.min(366, requestedDays));
        LocalDate today = LocalDate.now(ZONE);
        Instant to = today.plusDays(1).atStartOfDay(ZONE).toInstant();
        Instant from = today.minusDays(days - 1L).atStartOfDay(ZONE).toInstant();
        return compute(venueId, days, from, to);
    }

    VenueStats compute(Long venueId, int days, Instant from, Instant to) {
        List<VenueBookingRequest> rows = bookings
                .findByVenueIdAndStartAtGreaterThanEqualAndStartAtLessThan(venueId, from, to);
        List<VenueCourt> activeCourts = courts.findByVenueIdAndActiveTrueOrderByIdAsc(venueId);
        List<VenueOpeningHours> opening = hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(venueId);

        long openPerCourt = openMinutes(opening, from, to);
        int confirmed = 0, declined = 0, cancelled = 0, pending = 0, paid = 0;
        long bookedMinutes = 0, revenue = 0;
        int[] byWeekday = new int[7];
        int[] byHour = new int[24];
        Map<Long, long[]> perCourt = new HashMap<>(); // [confirmed, minutes]
        Map<String, Integer> perPlayer = new HashMap<>();

        for (VenueBookingRequest b : rows) {
            switch (b.getStatus()) {
                case CONFIRMED -> {
                    confirmed++;
                    long minutes = Math.max(0, Duration.between(b.getStartAt(), b.getEndAt()).toMinutes());
                    bookedMinutes += minutes;
                    if (b.getPriceCents() != null) revenue += b.getPriceCents();
                    if (b.getPaidConfirmedAt() != null) paid++;
                    ZonedDateTime start = b.getStartAt().atZone(ZONE);
                    byWeekday[start.getDayOfWeek().getValue() - 1]++;
                    byHour[start.getHour()]++;
                    long[] c = perCourt.computeIfAbsent(b.getCourtId(), k -> new long[2]);
                    c[0]++; c[1] += minutes;
                    if (b.getRequesterUsername() != null) {
                        perPlayer.merge(b.getRequesterUsername().toLowerCase(Locale.ROOT), 1, Integer::sum);
                    }
                }
                case DECLINED -> declined++;
                case CANCELLED -> cancelled++;
                case PENDING -> pending++;
            }
        }

        List<CourtStats> courtStats = new ArrayList<>();
        for (VenueCourt court : activeCourts) {
            long[] c = perCourt.getOrDefault(court.getId(), new long[2]);
            courtStats.add(new CourtStats(court.getId(), court.getName(), court.getSport(), (int) c[0],
                    c[1], openPerCourt, percent(c[1], openPerCourt)));
        }
        long openTotal = openPerCourt * activeCourts.size();
        int returning = (int) perPlayer.values().stream().filter(n -> n >= 2).count();
        long games = sessions.countAtVenueBetween(venueId, Date.from(from), Date.from(to));

        return new VenueStats(venueId, days, from, to, rows.size(), confirmed, declined, cancelled, pending,
                bookedMinutes, openTotal, percent(bookedMinutes, openTotal), revenue, paid,
                perPlayer.size(), returning, games, courtStats, byWeekday, byHour);
    }

    /** Open minutes of one court between two instants, from the weekly opening hours. */
    static long openMinutes(List<VenueOpeningHours> opening, Instant from, Instant to) {
        if (opening.isEmpty()) return 0;
        long total = 0;
        LocalDate day = from.atZone(ZONE).toLocalDate();
        LocalDate last = to.atZone(ZONE).toLocalDate();
        while (day.isBefore(last)) {
            int weekday = day.getDayOfWeek().getValue();
            for (VenueOpeningHours h : opening) {
                if (h.getDayOfWeek() != weekday) continue;
                long minutes = Duration.between(LocalTime.parse(h.getOpenTime()),
                        LocalTime.parse(h.getCloseTime())).toMinutes();
                if (minutes > 0) total += minutes;
            }
            day = day.plusDays(1);
        }
        return total;
    }

    private static Integer percent(long part, long whole) {
        if (whole <= 0) return null;
        return (int) Math.min(100, Math.round(part * 100.0 / whole));
    }
}
