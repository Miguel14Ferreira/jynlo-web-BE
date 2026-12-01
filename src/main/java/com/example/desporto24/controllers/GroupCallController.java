package com.example.desporto24.controllers;

import com.example.desporto24.service.GroupCallService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Calls in group conversations: see {@link GroupCallService}. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/calls/group/{kind}/{id}")
public class GroupCallController {
    private final GroupCallService calls;

    @GetMapping
    public GroupCallService.Status status(@PathVariable String kind, @PathVariable String id, Authentication auth) {
        return calls.status(auth.getName(), kind, id);
    }

    @PostMapping
    public GroupCallService.Session join(@PathVariable String kind, @PathVariable String id,
                                         @RequestBody(required = false) Map<String, String> body, Authentication auth) {
        return calls.join(auth.getName(), kind, id, body == null ? null : body.get("media"));
    }

    @PostMapping("/heartbeat")
    public GroupCallService.Status heartbeat(@PathVariable String kind, @PathVariable String id, Authentication auth) {
        return calls.heartbeat(auth.getName(), kind, id);
    }

    @PostMapping("/leave")
    public void leave(@PathVariable String kind, @PathVariable String id, Authentication auth) {
        calls.leave(auth.getName(), kind, id);
    }
}
