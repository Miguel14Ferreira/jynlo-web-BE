package com.example.desporto24.controllers;

import com.example.desporto24.service.CompanyService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class CompanyController {
    private final CompanyService service;

    public record MemberBody(String username, String role) {}
    public record RoleBody(String role) {}
    public record VenueBody(Long venueId) {}
    public record VerifyBody(Boolean verified) {}

    @PostMapping("/api/companies")
    public CompanyService.CompanyView create(@RequestBody CompanyService.CompanyInput body, Authentication auth) {
        return service.create(auth.getName(), body);
    }

    @GetMapping("/api/companies/mine")
    public List<CompanyService.MyCompany> mine(Authentication auth) { return service.mine(auth.getName()); }

    @GetMapping("/api/companies/{id}")
    public CompanyService.CompanyView get(@PathVariable Long id, Authentication auth) { return service.get(id, auth.getName()); }

    @PutMapping("/api/companies/{id}")
    public CompanyService.CompanyView update(@PathVariable Long id, @RequestBody CompanyService.CompanyInput body, Authentication auth) {
        return service.update(id, auth.getName(), body);
    }

    @GetMapping("/api/companies/{id}/overview")
    public CompanyService.Overview overview(@PathVariable Long id, @RequestParam(required = false) Integer days, Authentication auth) {
        return service.overview(id, auth.getName(), days);
    }

    @PostMapping("/api/companies/{id}/members")
    public CompanyService.CompanyView addMember(@PathVariable Long id, @RequestBody MemberBody body, Authentication auth) {
        return service.addMember(id, auth.getName(), body == null ? null : body.username(), body == null ? null : body.role());
    }

    @PutMapping("/api/companies/{id}/members/{username}")
    public CompanyService.CompanyView changeRole(@PathVariable Long id, @PathVariable String username,
                                                 @RequestBody RoleBody body, Authentication auth) {
        return service.changeRole(id, auth.getName(), username, body == null ? null : body.role());
    }

    @DeleteMapping("/api/companies/{id}/members/{username}")
    public CompanyService.CompanyView removeMember(@PathVariable Long id, @PathVariable String username, Authentication auth) {
        return service.removeMember(id, auth.getName(), username);
    }

    @PostMapping("/api/companies/{id}/venues")
    public CompanyService.CompanyView addVenue(@PathVariable Long id, @RequestBody VenueBody body, Authentication auth) {
        return service.addVenue(id, auth.getName(), body == null ? null : body.venueId());
    }

    @DeleteMapping("/api/companies/{id}/venues/{venueId}")
    public CompanyService.CompanyView removeVenue(@PathVariable Long id, @PathVariable Long venueId, Authentication auth) {
        return service.removeVenue(id, auth.getName(), venueId);
    }

    @GetMapping("/api/public/companies/{id}")
    public CompanyService.PublicCompany publicView(@PathVariable Long id) { return service.publicView(id); }

    @GetMapping("/api/public/venues/{venueId}/company")
    public Map<String, Object> venueCompany(@PathVariable Long venueId) {
        var c = service.companyOfVenue(venueId);
        return c == null ? Map.of() : Map.of("id", c.id(), "name", c.name());
    }

    @GetMapping("/api/admin/companies")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public List<CompanyService.AdminCompany> adminList() { return service.adminList(); }

    @PutMapping("/api/admin/companies/{id}/verified")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public CompanyService.AdminCompany verify(@PathVariable Long id, @RequestBody VerifyBody body) {
        return service.setVerified(id, body != null && Boolean.TRUE.equals(body.verified()));
    }
}
