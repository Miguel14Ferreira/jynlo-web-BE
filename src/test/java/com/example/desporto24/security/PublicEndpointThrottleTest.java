package com.example.desporto24.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PublicEndpointThrottleTest {
    @Test void limitsEachCallerPerHourWithoutAffectingOthers() {
        PublicEndpointThrottle throttle = new PublicEndpointThrottle();
        for (int i = 0; i < 3; i++) assertTrue(throttle.allowPerHour("a", "1.1.1.1", 3));
        assertFalse(throttle.allowPerHour("a", "1.1.1.1", 3));
        assertTrue(throttle.allowPerHour("a", "2.2.2.2", 3));
        assertTrue(throttle.allowPerHour("b", "1.1.1.1", 3), "separate actions have separate limits");
    }

    @Test void capsAnActionPerDay() {
        PublicEndpointThrottle throttle = new PublicEndpointThrottle();
        assertTrue(throttle.allowPerDay("x", 2));
        assertTrue(throttle.allowPerDay("x", 2));
        assertFalse(throttle.allowPerDay("x", 2));
    }
}
