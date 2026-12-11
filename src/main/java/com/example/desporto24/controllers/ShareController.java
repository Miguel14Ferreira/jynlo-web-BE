package com.example.desporto24.controllers;

import com.example.desporto24.service.ShareService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** «Partilhar»: conversations a post can be sent to, and sending it to several at once. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/share")
public class ShareController {
    private final ShareService share;

    @GetMapping("/targets")
    public List<ShareService.Target> targets(@RequestParam(defaultValue = "") String q, Authentication auth) {
        return share.targets(auth.getName(), q.length() > 60 ? q.substring(0, 60) : q);
    }

    @PostMapping("/send")
    public List<ShareService.Result> send(@RequestBody ShareService.SendRequest request, Authentication auth) {
        return share.send(auth.getName(), request);
    }
}
