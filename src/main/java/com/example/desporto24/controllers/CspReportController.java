package com.example.desporto24.controllers;

import com.example.desporto24.service.CspReportService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Browsers post Content-Security-Policy report-only violations here; admins read the summary. */
@RestController
@RequiredArgsConstructor
public class CspReportController {
    private final CspReportService service;

    @PostMapping(value = "/api/csp-report", consumes = "*/*")
    public ResponseEntity<Void> report(HttpServletRequest request) {
        // Read at most MAX_BODY + 1 bytes: anything bigger is ignored without buffering it.
        try (InputStream in = request.getInputStream()) {
            byte[] bytes = in.readNBytes(CspReportService.MAX_BODY + 1);
            if (bytes.length <= CspReportService.MAX_BODY) service.record(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // A broken report is simply dropped.
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/admin/csp-reports")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN') and @adminCurrentRoleGuard.admin(authentication)")
    public List<CspReportService.Summary> summary() {
        return service.summary();
    }
}
