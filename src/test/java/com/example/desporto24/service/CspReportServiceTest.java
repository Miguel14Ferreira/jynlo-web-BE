package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CspReportServiceTest {
    @Test void keepsOnlyDirectiveAndBlockedOriginAndCountsRepeats() {
        CspReportService service = new CspReportService();
        String report = "{\\"csp-report\\":{\\"document-uri\\":\\"https://jynlosports.com/menu/profiles/ana?x=1\\","
                + "\\"effective-directive\\":\\"script-src-elem\\",\\"blocked-uri\\":\\"https://evil.example/x.js?token=abc\\"}}";
        service.record(report);
        service.record(report);
        var rows = service.summary();
        assertEquals(1, rows.size());
        assertEquals("script-src-elem", rows.get(0).directive());
        assertEquals("https://evil.example", rows.get(0).blocked());
        assertEquals(2, rows.get(0).count());
    }

    @Test void readsReportingApiArraysAndInlineViolations() {
        CspReportService service = new CspReportService();
        service.record("[{\\"type\\":\\"csp-violation\\",\\"body\\":{\\"effectiveDirective\\":\\"style-src-attr\\",\\"blockedURL\\":\\"inline\\"}}]");
        assertEquals("inline", service.summary().get(0).blocked());
    }

    @Test void ignoresGarbageOversizedAndCapsDistinctEntries() {
        CspReportService service = new CspReportService();
        service.record("not json");
        service.record("x".repeat(CspReportService.MAX_BODY + 1));
        service.record("{\\"csp-report\\":{\\"effective-directive\\":\\"<script>\\",\\"blocked-uri\\":\\"x\\"}}");
        assertTrue(service.summary().isEmpty());
        for (int i = 0; i < CspReportService.MAX_KEYS + 50; i++) {
            service.record("{\\"csp-report\\":{\\"effective-directive\\":\\"img-src\\",\\"blocked-uri\\":\\"https://h" + i + ".example/\\"}}");
        }
        assertEquals(CspReportService.MAX_KEYS, service.summary().size());
    }
}
