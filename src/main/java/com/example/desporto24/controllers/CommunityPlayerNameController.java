package com.example.desporto24.controllers;

import com.example.desporto24.service.CommunityPlayerNameService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/communities/{communityId}/player-names")
public class CommunityPlayerNameController {
    private final CommunityPlayerNameService service;

    public record SettingsRequest(Boolean playersCanRename) {}
    public record RenameRequest(String name) {}

    @GetMapping
    public CommunityPlayerNameService.Settings settings(@PathVariable Long communityId, Authentication auth) {
        return service.settings(communityId, auth.getName());
    }

    @PutMapping
    public CommunityPlayerNameService.Settings update(@PathVariable Long communityId,
                                                     @RequestBody SettingsRequest request, Authentication auth) {
        return service.update(communityId, auth.getName(),
                request == null || !Boolean.FALSE.equals(request.playersCanRename()));
    }

    /** "O meu nome nesta comunidade": sets (or renames) the caller's own name in this community. */
    @PutMapping("/mine")
    public CommunityPlayerNameService.MyName setMine(@PathVariable Long communityId,
                                                    @RequestBody RenameRequest request, Authentication auth) {
        return service.setMine(communityId, auth.getName(), request == null ? null : request.name());
    }

    @PutMapping("/{playerId}")
    public CommunityPlayerNameService.MyName rename(@PathVariable Long communityId, @PathVariable Long playerId,
                                                   @RequestBody RenameRequest request, Authentication auth) {
        return service.rename(communityId, playerId, auth.getName(), request == null ? null : request.name());
    }

    @GetMapping("/all")
    public List<CommunityPlayerNameService.MyName> all(@PathVariable Long communityId, Authentication auth) {
        return service.all(communityId, auth.getName());
    }

    @GetMapping("/changes")
    public List<CommunityPlayerNameService.Change> changes(@PathVariable Long communityId, Authentication auth) {
        return service.changes(communityId, auth.getName());
    }
}
