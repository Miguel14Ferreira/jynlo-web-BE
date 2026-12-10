package com.example.desporto24.controllers;

import com.example.desporto24.configuration.SnidVenueImportData;
import com.example.desporto24.model.dto.venue.OpenStreetMapVenueImportRequest;
import com.example.desporto24.model.dto.venue.VenueResponse;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.repository.venue.VenueRepository;
import com.example.desporto24.service.VenueService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.core.task.TaskExecutor;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/admin/venues")
public class AdminVenueImportController {

    private final VenueService venueService;
    private final VenueRepository venueRepository;
    private final SnidVenueImportData snidVenueImportData;
    private final TaskExecutor taskExecutor;
    private final AtomicBoolean snidImportRunning = new AtomicBoolean(false);

    // Stories scheduling also registers a TaskExecutor (taskScheduler): name the one for background work.
    public AdminVenueImportController(VenueService venueService, VenueRepository venueRepository,
                                      SnidVenueImportData snidVenueImportData,
                                      @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor) {
        this.venueService = venueService;
        this.venueRepository = venueRepository;
        this.snidVenueImportData = snidVenueImportData;
        this.taskExecutor = taskExecutor;
    }

    // Bulk inserts are release-controlled. Admin access alone cannot trigger
    // thousands of inserts before source quality and duplicates are reviewed.
    @Value("${desporto.venues.snid.import-enabled:false}")
    private boolean snidImportEnabled;
    private volatile String snidImportStatus = "NOT_STARTED";
    private volatile Instant snidImportStartedAt;
    private volatile Instant snidImportFinishedAt;
    private volatile SnidVenueImportData.ImportResult snidImportResult;

    public record AdultsOnlyRequest(boolean adultsOnly) {}

    /** Admins mark or unmark a venue as adults-only (snooker, darts, bars…). */
    @PutMapping("/{id}/adults-only")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> setAdultsOnly(@PathVariable Long id, @RequestBody AdultsOnlyRequest request) {
        var venue = venueRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Recinto não encontrado"));
        venue.setAdultsOnly(request.adultsOnly());
        venueRepository.save(venue);
        return Map.of("id", venue.getId(), "adultsOnly", venue.isAdultsOnly());
    }

    public record CatalogHiddenRequest(boolean hidden) {}

    /** Whether a venue is hidden from the catalogue (for the admin button on the venue page). */
    @GetMapping("/{id}/hidden")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public Map<String, Object> catalogHidden(@PathVariable Long id) {
        var venue = venueRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Recinto não encontrado"));
        return Map.of("id", venue.getId(), "hidden", venue.isCatalogHidden());
    }

    /** Admins hide or show a venue in search, map and suggestions (reversible; games keep their venue). */
    @PutMapping("/{id}/hidden")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> setCatalogHidden(@PathVariable Long id, @RequestBody CatalogHiddenRequest request) {
        var venue = venueRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Recinto não encontrado"));
        venue.setCatalogHidden(request.hidden());
        venueRepository.save(venue);
        return Map.of("id", venue.getId(), "hidden", venue.isCatalogHidden());
    }

    @GetMapping("/coverage")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Map<String, Object> catalogueCoverage() {
        List<Map<String, Object>> byDistrict = venueRepository.coverageByDistrict().stream()
                .map(row -> {
                    Map<String, Object> entry = new java.util.LinkedHashMap<String, Object>();
                    String district = row[0] instanceof String value && !value.isBlank()
                            ? value : "(sem distrito)";
                    entry.put("district", district);
                    entry.put("total", ((Number) row[1]).longValue());
                    entry.put("withoutSports", ((Number) row[2]).longValue());
                    entry.put("withoutCoordinates", ((Number) row[3]).longValue());
                    return entry;
                }).sorted(java.util.Comparator.comparing(v -> (String) v.get("district")))
                .toList();
        return Map.of("total", venueRepository.count(), "districts", byDistrict);
    }

    @GetMapping("/imports/snid/status")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public Map<String, Object> snidImportStatus() {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("status", snidImportStatus);
        result.put("importEnabled", snidImportEnabled);
        result.put("running", snidImportRunning.get());
        result.put("startedAt", snidImportStartedAt);
        result.put("finishedAt", snidImportFinishedAt);
        result.put("processed", snidImportResult == null ? null : snidImportResult.processed());
        result.put("inserted", snidImportResult == null ? null : snidImportResult.inserted());
        result.put("skipped", snidImportResult == null ? null : snidImportResult.skipped());
        return result;
    }

    @GetMapping("/imports/snid/validate")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public Map<String, Object> validateSnidSource() {
        return snidVenueImportData.validateSource();
    }

    @PostMapping("/imports/snid")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.ACCEPTED)
    public void importSnidVenues() {
        if (!snidImportEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A importação SNID exige aprovação e ativação explícita");
        }
        if (!snidImportRunning.compareAndSet(false, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SNID import already running");
        }
        snidImportStatus = "RUNNING";
        snidImportStartedAt = Instant.now();
        snidImportFinishedAt = null;
        snidImportResult = null;
        try {
            taskExecutor.execute(() -> {
                try {
                    snidImportResult = snidVenueImportData.importVenues();
                    snidImportStatus = "FINISHED";
                } catch (Exception ex) {
                    snidImportStatus = "FAILED";
                    throw ex;
                } finally {
                    snidImportFinishedAt = Instant.now();
                    snidImportRunning.set(false);
                }
            });
        } catch (RuntimeException ex) {
            snidImportStatus = "FAILED";
            snidImportFinishedAt = Instant.now();
            snidImportRunning.set(false);
            throw ex;
        }
    }

    @PostMapping("/imports/openstreetmap/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public List<Map<String, Object>> previewOpenStreetMapVenues(
            @RequestBody @Valid List<OpenStreetMapVenueImportRequest> requests) {
        if (requests.size() > 25) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Maximum 25 venues per preview");
        }
        return requests.stream().map(request -> {
            Venue exactSource = venueRepository.findByInformationSourceAndSourceReference(
                    Venue.InformationSource.OPENSTREETMAP, request.sourceReference()).orElse(null);
            List<Venue> candidates = venueRepository
                    .findByCityContainingIgnoreCaseOrderByNameAsc(request.city()).stream()
                    .filter(venue -> {
                        boolean sameName = venue.getName().trim()
                                .equalsIgnoreCase(request.name().trim());
                        boolean near = request.latitude() != null && request.longitude() != null
                                && venue.getLatitude() != null && venue.getLongitude() != null
                                && Math.abs(venue.getLatitude() - request.latitude()) <= 0.0025
                                && Math.abs(venue.getLongitude() - request.longitude()) <= 0.0025;
                        return sameName || near;
                    })
                    .limit(10)
                    .toList();
            Map<String, Object> result = new java.util.LinkedHashMap<>();
            result.put("sourceReference", request.sourceReference());
            result.put("name", request.name());
            result.put("status", exactSource != null ? "EXISTING_SOURCE"
                    : candidates.isEmpty() ? "NO_CANDIDATE" : "REVIEW_CANDIDATES");
            result.put("candidates", candidates.stream().map(venue -> Map.of(
                    "id", venue.getId(),
                    "name", venue.getName(),
                    "city", venue.getCity()
            )).toList());
            return result;
        }).toList();
    }

    @PostMapping("/imports/openstreetmap")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public List<VenueResponse> importOpenStreetMapVenues(
            @RequestBody @Valid List<@Valid OpenStreetMapVenueImportRequest> requests) {
        if (requests.isEmpty() || requests.size() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Import requires between 1 and 100 venues per request");
        }
        return venueService.importOpenStreetMapVenues(requests);
    }
}
