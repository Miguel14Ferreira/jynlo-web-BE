package com.example.desporto24.controllers;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.service.CityCentreService;
import com.example.desporto24.service.weather.IpmaWeatherService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** IPMA forecast for an outdoor game in the next 5 days; 204 when there is none to show. */
@RestController
@RequestMapping("/api/sessions")
public class SessionWeatherController {
    static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");
    private final SessionRepository sessions;
    private final IpmaWeatherService weather;
    @Autowired(required = false) private CityCentreService cityCentres;
    /** Same access rules as opening the game. */
    @Autowired(required = false) private com.example.desporto24.service.interfaces.SessionService sessionAccess;

    public SessionWeatherController(SessionRepository sessions, IpmaWeatherService weather) {
        this.sessions = sessions; this.weather = weather;
    }

    @GetMapping("/{id}/weather")
    @Transactional(readOnly = true)
    public ResponseEntity<IpmaWeatherService.Forecast> forecast(@PathVariable Long id, Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        try {
            if (sessionAccess != null) sessionAccess.getById(id, auth.getName());
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Session s = sessions.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!wantsForecast(s, Instant.now())) return ResponseEntity.noContent().build();
        Double lat = s.getLatitude(), lon = s.getLongitude();
        if ((lat == null || lon == null) && s.getVenue() != null) { lat = s.getVenue().getLatitude(); lon = s.getVenue().getLongitude(); }
        if ((lat == null || lon == null) && cityCentres != null && s.getCity() != null) {
            var c = cityCentres.centreOf(s.getCity()).orElse(null);
            if (c != null) { lat = c.latitude(); lon = c.longitude(); }
        }
        if (lat == null || lon == null) return ResponseEntity.noContent().build();
        LocalDate day = s.getGameDate().toInstant().atZone(LISBON).toLocalDate();
        return weather.forecast(lat, lon, day).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    /** Not cancelled, not indoors, starting from now up to IPMA's 5-day horizon. */
    static boolean wantsForecast(Session s, Instant now) {
        if (s.getGameDate() == null || s.getStatus() == SessionStatus.CANCELLED) return false;
        Venue v = s.getVenue();
        if (v != null && (v.getEnvironmentType() == Venue.EnvironmentType.INDOOR
                || (v.getEnvironmentType() == null && v.isIndoor()))) return false;
        Instant start = s.getGameDate().toInstant();
        if (start.isBefore(now.minus(Duration.ofHours(3)))) return false;
        LocalDate today = now.atZone(LISBON).toLocalDate();
        return !start.atZone(LISBON).toLocalDate().isAfter(today.plusDays(4));
    }
}
