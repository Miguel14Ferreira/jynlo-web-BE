package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VenueMapServiceTest {
    @Test
    void acceptsPortugalAndRejectsBrokenOrHugeAreas() {
        assertDoesNotThrow(() -> VenueMapService.validate(36.8, 42.2, -9.6, -6.1));
        assertDoesNotThrow(() -> VenueMapService.validate(32.0, 40.0, -31.5, -6.0));
        assertThrows(IllegalArgumentException.class, () -> VenueMapService.validate(42, 36, -9, -6));
        assertThrows(IllegalArgumentException.class, () -> VenueMapService.validate(-80, 80, -170, 170));
        assertThrows(IllegalArgumentException.class, () -> VenueMapService.validate(Double.NaN, 40, -9, -6));
    }
}
