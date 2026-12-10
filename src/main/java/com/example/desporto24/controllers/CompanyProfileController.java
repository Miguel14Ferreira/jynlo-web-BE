package com.example.desporto24.controllers;

import com.example.desporto24.service.CompanyProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/** The company profile (company version of a normal profile): follow, posts, @handle, logo and cover. */
@RestController
@RequiredArgsConstructor
public class CompanyProfileController {
    private final CompanyProfileService service;

    /** Signed out: anonymous view (verified companies only). */
    @GetMapping("/api/public/companies/profile/{key}")
    public CompanyProfileService.Profile publicProfile(@PathVariable String key) {
        return service.profile(key, null);
    }

    /** Signed in: same profile plus follow state and management buttons. */
    @GetMapping("/api/companies/profile/{key}")
    @PreAuthorize("isAuthenticated()")
    public CompanyProfileService.Profile profile(@PathVariable String key, Authentication auth) {
        return service.profile(key, signedIn(auth));
    }

    @GetMapping("/api/public/companies/search")
    public List<CompanyProfileService.SearchResult> search(@RequestParam(defaultValue = "") String q) {
        return service.search(q);
    }

    @PostMapping("/api/companies/{id}/follow")
    @PreAuthorize("isAuthenticated()")
    public Map<String, String> follow(@PathVariable Long id, Authentication auth) {
        return Map.of("relation", service.follow(id, auth.getName()));
    }

    @DeleteMapping("/api/companies/{id}/follow")
    @PreAuthorize("isAuthenticated()")
    public Map<String, String> unfollow(@PathVariable Long id, Authentication auth) {
        return Map.of("relation", service.unfollow(id, auth.getName()));
    }

    @GetMapping("/api/companies/{id}/follow-requests")
    @PreAuthorize("isAuthenticated()")
    public List<CompanyProfileService.Request> requests(@PathVariable Long id, Authentication auth) {
        return service.requests(id, auth.getName());
    }

    @PostMapping("/api/companies/{id}/follow-requests/{username}/accept")
    @PreAuthorize("isAuthenticated()")
    public List<CompanyProfileService.Request> accept(@PathVariable Long id, @PathVariable String username, Authentication auth) {
        return service.decide(id, auth.getName(), username, true);
    }

    @DeleteMapping("/api/companies/{id}/follow-requests/{username}")
    @PreAuthorize("isAuthenticated()")
    public List<CompanyProfileService.Request> decline(@PathVariable Long id, @PathVariable String username, Authentication auth) {
        return service.decide(id, auth.getName(), username, false);
    }

    public record PostInput(String body) {}

    @PostMapping("/api/companies/{id}/posts")
    @PreAuthorize("isAuthenticated()")
    public CompanyProfileService.Post publish(@PathVariable Long id, @RequestBody PostInput in, Authentication auth) {
        return service.publish(id, auth.getName(), in == null ? null : in.body());
    }

    @DeleteMapping("/api/companies/{id}/posts/{postId}")
    @PreAuthorize("isAuthenticated()")
    public void deletePost(@PathVariable Long id, @PathVariable Long postId, Authentication auth) {
        service.deletePost(id, postId, auth.getName());
    }

    @GetMapping("/api/companies/following/posts")
    @PreAuthorize("isAuthenticated()")
    public List<CompanyProfileService.Post> following(Authentication auth) {
        return service.following(auth.getName());
    }

    @PutMapping("/api/companies/{id}/profile")
    @PreAuthorize("isAuthenticated()")
    public CompanyProfileService.ProfileSettings settings(@PathVariable Long id,
            @RequestBody CompanyProfileService.ProfileSettings in, Authentication auth) {
        return service.updateSettings(id, auth.getName(), in);
    }

    @PutMapping(value = "/api/companies/{id}/{kind:logo|cover}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("isAuthenticated()")
    public CompanyProfileService.Profile upload(@PathVariable Long id, @PathVariable String kind,
            @RequestPart("image") MultipartFile file, Authentication auth) {
        return service.uploadImage(id, auth.getName(), kind, file);
    }

    @DeleteMapping("/api/companies/{id}/{kind:logo|cover}")
    @PreAuthorize("isAuthenticated()")
    public CompanyProfileService.Profile removeImage(@PathVariable Long id, @PathVariable String kind, Authentication auth) {
        return service.removeImage(id, auth.getName(), kind);
    }

    private static String signedIn(Authentication auth) {
        return auth == null || auth instanceof AnonymousAuthenticationToken ? null : auth.getName();
    }
}
