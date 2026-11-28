package com.example.desporto24.controllers;

import com.example.desporto24.service.CommunityPlayerBlockService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/communities/{communityId}/player-blocks")
public class CommunityPlayerBlockController {
    private final CommunityPlayerBlockService service;

    @GetMapping
    public List<CommunityPlayerBlockService.BlockView> list(@PathVariable Long communityId, Authentication auth) {
        return service.list(communityId, auth.getName());
    }

    @PostMapping
    public CommunityPlayerBlockService.BlockView block(@PathVariable Long communityId,
            @RequestBody CommunityPlayerBlockService.BlockRequest request, Authentication auth) {
        return service.block(communityId, auth.getName(), request);
    }

    @DeleteMapping("/{blockId}")
    public ResponseEntity<Void> lift(@PathVariable Long communityId, @PathVariable Long blockId, Authentication auth) {
        service.lift(communityId, blockId, auth.getName());
        return ResponseEntity.noContent().build();
    }
}
