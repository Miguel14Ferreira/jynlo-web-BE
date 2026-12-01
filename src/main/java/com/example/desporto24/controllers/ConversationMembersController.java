package com.example.desporto24.controllers;

import com.example.desporto24.service.ConversationMembersService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/conversations/{kind}/{id}/members")
public class ConversationMembersController {
    private final ConversationMembersService members;

    @GetMapping
    public ConversationMembersService.Members list(@PathVariable String kind, @PathVariable String id, Authentication auth) {
        return members.members(auth.getName(), kind, id);
    }
}
