package com.example.desporto24.service;

import com.example.desporto24.model.venue.VenueBookingRequest;
import com.example.desporto24.model.venue.VenueCourt;
import com.example.desporto24.model.venue.VenueOpeningHours;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.venue.VenueBookingRequestRepository;
import com.example.desporto24.repository.venue.VenueCourtRepository;
import com.example.desporto24.repository.venue.VenueOpeningHoursRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VenueStatsServiceTest {
    private final VenueBookingService access = mock(VenueBookingService.class);
    private final VenueBookingRequestRepository bookings = mock(VenueBookingRequestRepository.class);
    private final VenueCourtRepository courts = mock(VenueCourtRepository.class);
    private final VenueOpeningHoursRepository hours = mock(VenueOpeningHoursRepository.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final VenueStatsService service = new VenueStatsService(access, bookings, courts, hours, sessions);

    private static VenueBookingRequest booking(long court, String user, String start, int minutes,
                                               VenueBookingRequest.Status status, Integer price, boolean paid) {
        VenueBookingRequest b = new VenueBookingRequest();
        b.setCourtId(court);
        b.setRequesterUsername(user);
        b.setStartAt(Instant.parse(start));
        b.setEndAt(Instant.parse(start).plusSeconds(minutes * 60L));
        b.setStatus(status);
        b.setPriceCents(price);
        if (paid) b.setPaidConfirmedAt(Instant.parse(start));
        return b;
    }

    @Test
    void countsOccupancyRevenueAndReturningPlayers() {
        // Monday 7 to Sunday 13 December 2026, Lisbon = UTC in winter.
        Instant from = LocalDate.of(2026, 12, 7).atStartOfDay(VenueStatsService.ZONE).toInstant();
        Instant to = LocalDate.of(2026, 12, 14).atStartOfDay(VenueStatsService.ZONE).toInstant();
        VenueCourt c1 = new VenueCourt(); c1.setId(1L); c1.setName("Campo 1"); c1.setSport("Padel");
        VenueCourt c2 = new VenueCourt(); c2.setId(2L); c2.setName("Campo 2"); c2.setSport("Padel");
        when(courts.findByVenueIdAndActiveTrueOrderByIdAsc(5L)).thenReturn(List.of(c1, c2));
        VenueOpeningHours monday = new VenueOpeningHours();
        monday.setDayOfWeek((short) 1); monday.setOpenTime("18:00"); monday.setCloseTime("23:00");
        when(hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(5L)).thenReturn(List.of(monday));
        when(bookings.findByVenueIdAndStartAtGreaterThanEqualAndStartAtLessThan(5L, from, to)).thenReturn(List.of(
                booking(1, "Ana", "2026-12-07T19:00:00Z", 90, VenueBookingRequest.Status.CONFIRMED, 2400, true),
                booking(1, "ana", "2026-12-07T21:00:00Z", 60, VenueBookingRequest.Status.CONFIRMED, 2000, false),
                booking(2, "rui", "2026-12-07T19:00:00Z", 90, VenueBookingRequest.Status.CONFIRMED, null, false),
                booking(2, "eva", "2026-12-08T19:00:00Z", 90, VenueBookingRequest.Status.DECLINED, 2400, false),
                booking(2, "eva", "2026-12-09T19:00:00Z", 90, VenueBookingRequest.Status.CANCELLED, 2400, false)));
        when(sessions.countAtVenueBetween(eq(5L), any(), any())).thenReturn(3L);

        var stats = service.compute(5L, 7, from, to);

        assertThat(stats.requested()).isEqualTo(5);
        assertThat(stats.confirmed()).isEqualTo(3);
        assertThat(stats.declined()).isEqualTo(1);
        assertThat(stats.cancelled()).isEqualTo(1);
        assertThat(stats.bookedMinutes()).isEqualTo(240);
        assertThat(stats.openMinutes()).isEqualTo(600); // 300 min on Monday x 2 courts
        assertThat(stats.occupancyPercent()).isEqualTo(40);
        assertThat(stats.estimatedRevenueCents()).isEqualTo(4400);
        assertThat(stats.paidConfirmed()).isEqualTo(1);
        assertThat(stats.players()).isEqualTo(2);
        assertThat(stats.returningPlayers()).isEqualTo(1);
        assertThat(stats.games()).isEqualTo(3);
        assertThat(stats.courts()).extracting(VenueStatsService.CourtStats::occupancyPercent).containsExactly(50, 30);
        assertThat(stats.confirmedByWeekday()[0]).isEqualTo(3);
        assertThat(stats.confirmedByHour()[19]).isEqualTo(2);
    }

    @Test
    void noOpeningHoursMeansNoOccupancyFigure() {
        when(courts.findByVenueIdAndActiveTrueOrderByIdAsc(5L)).thenReturn(List.of());
        when(hours.findByVenueIdOrderByDayOfWeekAscOpenTimeAsc(5L)).thenReturn(List.of());
        when(bookings.findByVenueIdAndStartAtGreaterThanEqualAndStartAtLessThan(anyLong(), any(), any())).thenReturn(List.of());
        var stats = service.compute(5L, 30, Instant.parse("2026-11-01T00:00:00Z"), Instant.parse("2026-12-01T00:00:00Z"));
        assertThat(stats.occupancyPercent()).isNull();
        assertThat(stats.requested()).isZero();
    }

    @Test
    void onlyManagersSeeStatistics() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(access).requireManagerOrAdminAccess(5L, "intruso");
        assertThatThrownBy(() -> service.stats(5L, "intruso", 30)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(bookings);
    }
}
