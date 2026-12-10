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

    /** The same window length just before, for «+12% than the previous 30 days». */
    public record Previous(int confirmed, Integer occupancyPercent, long estimatedRevenueCents, int players) {}

    public record DayPoint(LocalDate date, int confirmed, long bookedMinutes, Integer occupancyPercent) {}

    /** A weekly period that is open but almost never booked: a candidate for an open game. */
    public record QuietSlot(int dayOfWeek, String startTime, String endTime, Integer occupancyPercent, String nextDate) {}

    public record VenueStats(Long venueId, int days, Instant from, Instant to, Long courtId,
                             int requested, int confirmed, int declined, int cancelled, int pending,
                             long bookedMinutes, long openMinutes, Integer occupancyPercent,
                             Double averageBookedHoursPerCourtPerDay,
                             long estimatedRevenueCents, int paidConfirmed,
                             int unpaidPast, long unpaidPastCents,
                             int players, int returningPlayers, long games,
                             List<CourtStats> courts, int[] confirmedByWeekday, int[] confirmedByHour,
                             List<DayPoint> daily, Previous previous, List<QuietSlot> quietSlots) {}

    @Transactional(readOnly = true)
    public VenueStats stats(Long venueId, String username, Integer requestedDays) {
        return stats(venueId, username, requestedDays, null);
    }

    @Transactional(readOnly = true)
    public VenueStats stats(Long venueId, String username, Integer requestedDays, Long courtId) {
        access.requireManagerOrAdminAccess(venueId, username);
        int days = requestedDays == null ? 30 : Math.max(1, Math.min(366, requestedDays));
        LocalDate today = LocalDate.now(ZONE);
        Instant to = today.plusDays(1).atStartOfDay(ZONE).toInstant();
        Instant from = today.minusDays(days - 1L).atStartOfDay(ZONE).toInstant();
        return compute(venueId, days, from, to, courtId, Instant.now());
    }

    VenueStats compute(Long venueId, int days, Instant from, Instant to) {
        return compute(venueId, days, from, to, null, to);
    }

    VenueStats compute(Long venueId, int days, Instant from, Instant to, Long courtId, Instant now) {
        List<VenueCourt> activeCourts = courts.findByVenueIdAndActiveTrueOrderByIdAsc(venueId);
        List<VenueCourt> allActive = activeCourts;
        if (courtId != null) activeCourts = activeCourts.stream().filter(c -> courtId.equals(c.getId())).toList();
        List<VenueBookingRequest> rows = bookings
                .findByVenueIdAndStartAtGreaterThanEqualAndStartAtLessThan(venueId, from, to).stream()
                .filter(b -> courtId == null || courtId.equals(b.getCourtId())).toList();
        List<VenueOpeningHours> opening = hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(venueId);

        long openPerCourt = openMinutes(opening, from, to);
        int confirmed = 0, declined = 0, cancelled = 0, pending = 0, paid = 0, unpaid = 0;
        long bookedMinutes = 0, revenue = 0, unpaidCents = 0;
        Map<LocalDate, long[]> perDay = new HashMap<>(); // [confirmed, minutes]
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
                    else if (b.getStartAt().isBefore(now)) {
                        unpaid++;
                        if (b.getPriceCents() != null) unpaidCents += b.getPriceCents();
                    }
                    ZonedDateTime start = b.getStartAt().atZone(ZONE);
                    long[] d = perDay.computeIfAbsent(start.toLocalDate(), k -> new long[2]);
                    d[0]++; d[1] += minutes;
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
        long games = courtId == null ? sessions.countAtVenueBetween(venueId, Date.from(from), Date.from(to)) : 0;

        List<DayPoint> daily = new ArrayList<>();
        for (LocalDate day = from.atZone(ZONE).toLocalDate(); day.isBefore(to.atZone(ZONE).toLocalDate()); day = day.plusDays(1)) {
            long[] d = perDay.getOrDefault(day, new long[2]);
            long open = openMinutes(opening, day.atStartOfDay(ZONE).toInstant(), day.plusDays(1).atStartOfDay(ZONE).toInstant())
                    * activeCourts.size();
            daily.add(new DayPoint(day, (int) d[0], d[1], percent(d[1], open)));
        }

        Previous previous = previous(venueId, days, from, courtId, activeCourts.size(), openPerCourtFor(opening, from, days));
        Double average = activeCourts.isEmpty() ? null
                : Math.round(bookedMinutes / 60.0 / activeCourts.size() / days * 10) / 10.0;
        List<QuietSlot> quiet = days >= 14 && courtId == null
                ? quietSlots(opening, rows, from, to, allActive.size(), now) : List.of();

        return new VenueStats(venueId, days, from, to, courtId, rows.size(), confirmed, declined, cancelled, pending,
                bookedMinutes, openTotal, percent(bookedMinutes, openTotal), average, revenue, paid,
                unpaid, unpaidCents, perPlayer.size(), returning, games, courtStats, byWeekday, byHour,
                daily, previous, quiet);
    }

    private static long openPerCourtFor(List<VenueOpeningHours> opening, Instant to, int days) {
        Instant from = to.atZone(ZONE).toLocalDate().minusDays(days).atStartOfDay(ZONE).toInstant();
        return openMinutes(opening, from, to);
    }

    private Previous previous(Long venueId, int days, Instant currentFrom, Long courtId, int courtCount, long openPerCourt) {
        Instant from = currentFrom.atZone(ZONE).toLocalDate().minusDays(days).atStartOfDay(ZONE).toInstant();
        int confirmed = 0; long minutes = 0, revenue = 0;
        java.util.Set<String> players = new java.util.HashSet<>();
        for (VenueBookingRequest b : bookings.findByVenueIdAndStartAtGreaterThanEqualAndStartAtLessThan(venueId, from, currentFrom)) {
            if (courtId != null && !courtId.equals(b.getCourtId())) continue;
            if (b.getStatus() != VenueBookingRequest.Status.CONFIRMED) continue;
            confirmed++;
            minutes += Math.max(0, Duration.between(b.getStartAt(), b.getEndAt()).toMinutes());
            if (b.getPriceCents() != null) revenue += b.getPriceCents();
            if (b.getRequesterUsername() != null) players.add(b.getRequesterUsername().toLowerCase(Locale.ROOT));
        }
        return new Previous(confirmed, percent(minutes, openPerCourt * courtCount), revenue, players.size());
    }

    /**
     * Weekly open hours (per weekday and hour) whose occupancy stayed under 20 % in the window,
     * merged into ranges; at most four, quietest first. Only hours the venue is open.
     */
    static List<QuietSlot> quietSlots(List<VenueOpeningHours> opening, List<VenueBookingRequest> rows,
                                      Instant from, Instant to, int courtCount, Instant now) {
        if (opening.isEmpty() || courtCount == 0) return List.of();
        long[][] open = new long[8][24];   // minutes open per weekday/hour across the window, per court
        long[][] booked = new long[8][24]; // confirmed minutes across all courts
        for (LocalDate day = from.atZone(ZONE).toLocalDate(); day.isBefore(to.atZone(ZONE).toLocalDate()); day = day.plusDays(1)) {
            int wd = day.getDayOfWeek().getValue();
            for (VenueOpeningHours h : opening) {
                if (h.getDayOfWeek() != wd) continue;
                LocalTime o = LocalTime.parse(h.getOpenTime()), c = LocalTime.parse(h.getCloseTime());
                for (int hour = o.getHour(); hour < 24; hour++) {
                    LocalTime hs = LocalTime.of(hour, 0);
                    LocalTime he = hour == 23 ? LocalTime.MAX : LocalTime.of(hour + 1, 0);
                    LocalTime s = o.isAfter(hs) ? o : hs, e = c.isBefore(he) ? c : he;
                    if (!e.isAfter(s)) { if (!hs.isBefore(c)) break; continue; }
                    open[wd][hour] += Duration.between(s, e).toMinutes();
                }
            }
        }
        for (VenueBookingRequest b : rows) {
            if (b.getStatus() != VenueBookingRequest.Status.CONFIRMED) continue;
            ZonedDateTime cursor = b.getStartAt().atZone(ZONE), end = b.getEndAt().atZone(ZONE);
            while (cursor.isBefore(end)) {
                ZonedDateTime next = cursor.withMinute(0).withSecond(0).withNano(0).plusHours(1);
                ZonedDateTime stop = next.isBefore(end) ? next : end;
                booked[cursor.getDayOfWeek().getValue()][cursor.getHour()] += Duration.between(cursor, stop).toMinutes();
                cursor = stop;
            }
        }
        record Range(int wd, int start, int end, long open, long booked) {}
        List<Range> ranges = new ArrayList<>();
        for (int wd = 1; wd <= 7; wd++) {
            int start = -1; long o = 0, bk = 0;
            for (int hour = 0; hour <= 24; hour++) {
                boolean quiet = hour < 24 && open[wd][hour] >= 30
                        && booked[wd][hour] * 100 < open[wd][hour] * courtCount * 20L;
                if (quiet) {
                    if (start < 0) { start = hour; o = 0; bk = 0; }
                    o += open[wd][hour] * courtCount; bk += booked[wd][hour];
                } else if (start >= 0) {
                    if (hour - start >= 2) ranges.add(new Range(wd, start, hour, o, bk));
                    start = -1;
                }
            }
        }
        LocalDate today = now.atZone(ZONE).toLocalDate();
        return ranges.stream()
                .sorted(java.util.Comparator.comparingDouble((Range r) -> (double) r.booked() / r.open())
                        .thenComparing(r -> -(r.end() - r.start())))
                .limit(4)
                .map(r -> {
                    LocalDate next = today.plusDays(1);
                    while (next.getDayOfWeek().getValue() != r.wd()) next = next.plusDays(1);
                    return new QuietSlot(r.wd(), String.format("%02d:00", r.start()), String.format("%02d:00", r.end() % 24),
                            percent(r.booked(), r.open()), next.toString());
                })
                .toList();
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
