package com.example.desporto24.controllers;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.venue.Venue;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/** Test bridge to the package-private rule. */
public final class SessionWeatherControllerAccess {
    private SessionWeatherControllerAccess() {}

    /** indoor flag, environment type name (or null), days from now. */
    public static boolean check(boolean indoor, String environment, int daysAhead) {
        Instant now = Instant.parse("2026-12-11T12:00:00Z");
        Session s = new Session();
        s.setStatus(SessionStatus.OPEN);
        s.setGameDate(Date.from(now.plus(Duration.ofDays(daysAhead))));
        Venue v = new Venue();
        v.setIndoor(indoor);
        if (environment != null) v.setEnvironmentType(Venue.EnvironmentType.valueOf(environment));
        s.setVenue(v);
        return SessionWeatherController.wantsForecast(s, now);
    }
}
