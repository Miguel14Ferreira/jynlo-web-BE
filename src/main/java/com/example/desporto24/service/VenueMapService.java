package com.example.desporto24.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Venues for the «Jogar» map: a light list (no details) inside the visible area. Venues have a public
 * address, so they are shown at their real place (unlike games, which use approximate zones).
 */
@Service
public class VenueMapService {
    /** Every catalogue venue fits: the zoomed-out map shows them all (the client groups them into bubbles). */
    static final int MAX = 20000;

    public record MapVenue(Long id, String name, String city, String sports, double latitude, double longitude,
                           boolean acceptsBookings) {}

    private final JdbcTemplate jdbc;
    private final AdultVenueAccess adultVenueAccess;

    public VenueMapService(JdbcTemplate jdbc, AdultVenueAccess adultVenueAccess) {
        this.jdbc = jdbc;
        this.adultVenueAccess = adultVenueAccess;
    }

    public List<MapVenue> inArea(double minLat, double maxLat, double minLon, double maxLon) {
        return inArea(minLat, maxLat, minLon, maxLon, false);
    }

    /** bookableOnly: zoomed-out views show only the venues that take bookings in Jynlo. */
    public List<MapVenue> inArea(double minLat, double maxLat, double minLon, double maxLon, boolean bookableOnly) {
        validate(minLat, maxLat, minLon, maxLon);
        boolean adult = adultVenueAccess != null && adultVenueAccess.viewerIsAdult();
        Set<Long> bookable = new HashSet<>(jdbc.queryForList("""
                select distinct m.venue_id from venue_manager m
                 where exists (select 1 from venue_court c where c.venue_id = m.venue_id and c.active = true)
                   and exists (select 1 from venue_opening_hours h where h.venue_id = m.venue_id)
                   and not exists (select 1 from venue_booking_pause p where p.venue_id = m.venue_id)
                """, Long.class));
        if (bookableOnly && bookable.isEmpty()) return List.of();
        String onlyBookable = bookableOnly
                ? " and id in (" + String.join(",", bookable.stream().map(String::valueOf).toList()) + ")" : "";
        // Dense areas (Lisbon, Porto) can have more than MAX: keep the ones nearest the middle of the
        // map, and always the venues that take bookings.
        double cLat = (minLat + maxLat) / 2, cLon = (minLon + maxLon) / 2;
        String bookableFirst = "";
        List<MapVenue> first = new java.util.ArrayList<>();
        if (!bookableOnly && !bookable.isEmpty()) {
            first.addAll(inArea(minLat, maxLat, minLon, maxLon, true));
            bookableFirst = " and id not in (" + String.join(",", bookable.stream().map(String::valueOf).toList()) + ")";
        }
        List<MapVenue> rest = jdbc.query("""
                select id, name, city, sports, latitude, longitude from venue
                 where catalog_hidden = false and (? or adults_only = false)
                   and latitude between ? and ? and longitude between ? and ?
                """ + onlyBookable + bookableFirst
                + " order by (latitude - ?) * (latitude - ?) + (longitude - ?) * (longitude - ?), id limit ?", (rs, i) -> {
                    long id = rs.getLong("id");
                    return new MapVenue(id, rs.getString("name"), rs.getString("city"), rs.getString("sports"),
                            rs.getDouble("latitude"), rs.getDouble("longitude"), bookable.contains(id));
                }, adult, minLat, maxLat, minLon, maxLon, cLat, cLat, cLon, cLon, MAX);
        if (first.isEmpty()) return rest;
        first.addAll(rest.subList(0, Math.min(rest.size(), Math.max(0, MAX - first.size()))));
        return first;
    }

    static void validate(double minLat, double maxLat, double minLon, double maxLon) {
        boolean ok = Double.isFinite(minLat) && Double.isFinite(maxLat) && Double.isFinite(minLon) && Double.isFinite(maxLon)
                && minLat >= -90 && maxLat <= 90 && minLon >= -180 && maxLon <= 180
                && minLat < maxLat && minLon < maxLon
                // Roughly the size of Portugal plus the islands at most.
                && maxLat - minLat <= 25 && maxLon - minLon <= 40;
        if (!ok) throw new IllegalArgumentException("Área do mapa inválida");
    }
}
