package com.example.desporto24.controllers;

import com.example.desporto24.service.CommunityPreviewService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** What a non-member sees before joining a community. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/communities")
public class CommunityPreviewController {

    private final CommunityPreviewService previews;

    @GetMapping("/{id}/preview")
    public CommunityPreviewService.Preview preview(@PathVariable long id, Authentication authentication) {
        return previews.preview(id, authentication.getName());
    }
}
