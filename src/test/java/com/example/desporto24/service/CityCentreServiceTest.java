package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CityCentreServiceTest {
    private final CityCentreService offline = new CityCentreService(null, false);

    @Test
    void knowsCommonCitiesInAnyLanguageCaseAndAccents() {
        var lisboa = offline.centreOf("Lisboa").orElseThrow();
        assertEquals(lisboa, offline.centreOf(" LISBON ").orElseThrow());
        assertEquals(lisboa, offline.centreOf("Lisbon, Portugal").orElseThrow());
        assertEquals(offline.centreOf("Setúbal"), offline.centreOf("setubal"));
        assertEquals(38.72, lisboa.latitude(), 0.05);
        assertEquals(-9.14, lisboa.longitude(), 0.05);
    }

    @Test
    void unknownOrInvalidCitiesHaveNoCentreWithoutLookup() {
        assertTrue(offline.centreOf("Aldeia Desconhecida").isEmpty());
        assertTrue(offline.centreOf(" ").isEmpty());
        assertTrue(offline.centreOf(null).isEmpty());
        assertTrue(offline.centreOf("x".repeat(200)).isEmpty());
    }

    @Test
    void readsPhotonCoordinatesAndRejectsBadOnes() throws Exception {
        var centre = offline.parse("{\"features\":[{\"geometry\":{\"coordinates\":[-8.61,41.15]}}]}");
        assertEquals(41.15, centre.latitude(), 1e-9);
        assertEquals(-8.61, centre.longitude(), 1e-9);
        assertNull(offline.parse("{\"features\":[]}"));
        assertNull(offline.parse("{\"features\":[{\"geometry\":{\"coordinates\":[200,95]}}]}"));
    }

    @Test
    void englishCityNamesAreSavedInPortuguese() {
        assertEquals("Lisboa", CityCentreService.portugueseName(" Lisbon "));
        assertEquals("Porto", CityCentreService.portugueseName("OPORTO"));
        assertEquals("Açores", CityCentreService.portugueseName("Azores"));
        assertEquals("Lisboa", CityCentreService.portugueseName("Lisboa"));
        assertEquals("Madrid", CityCentreService.portugueseName("Madrid"));
        assertEquals("Lisbon, Portugal", CityCentreService.portugueseName("Lisbon, Portugal"));
        assertNull(CityCentreService.portugueseName(null));
    }
}
