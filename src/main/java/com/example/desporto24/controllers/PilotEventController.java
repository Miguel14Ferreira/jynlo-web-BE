package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.analytics.PilotAccessEventRequest;
import com.example.desporto24.service.PilotEventService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/pilot/events")
public class PilotEventController {

    private final PilotEventService pilotEventService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.security.PublicEndpointThrottle throttle;

    @PostMapping("/access")
    public ResponseEntity<Void> recordAccess(
            @RequestBody @Valid PilotAccessEventRequest request,
            jakarta.servlet.http.HttpServletRequest http) {
        // Public endpoint that writes rows: cap per IP and per day so it cannot fill the database.
        if (throttle == null || (throttle.allowPerHour("pilot-access", http.getRemoteAddr(), 20)
                && throttle.allowPerDay("pilot-access", 3000))) {
            pilotEventService.recordFirstAccess(request.deviceId(), request.cohort());
        }
        // Always 202, so a caller cannot probe the limits.
        return ResponseEntity.accepted().build();
    }
}
