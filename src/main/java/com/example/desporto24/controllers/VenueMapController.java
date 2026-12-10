package com.example.desporto24.controllers;

import com.example.desporto24.service.VenueMapService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Venues inside the visible map area («Jogar» → Mapa). Public, like the venue catalogue. */
@RestController
@RequiredArgsConstructor
public class VenueMapController {
    private final VenueMapService service;

    @GetMapping("/api/venues/map")
    public List<VenueMapService.MapVenue> inArea(@RequestParam double minLat, @RequestParam double maxLat,
                                                 @RequestParam double minLon, @RequestParam double maxLon,
                                                 @RequestParam(defaultValue = "false") boolean bookableOnly) {
        return service.inArea(minLat, maxLat, minLon, maxLon, bookableOnly);
    }
}
