package com.example.desporto24.controllers;

import com.example.desporto24.service.clienterror.ErrorLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Administração → Erros: errors from the app, the website and the server, grouped and counted. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/errors")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class AdminErrorController {
    private final ErrorLogService errors;

    @GetMapping
    public List<ErrorLogService.ErrorItem> list(@RequestParam(defaultValue = "7") int days,
                                                @RequestParam(defaultValue = "false") boolean resolved) {
        return errors.list(days, resolved);
    }

    @PostMapping("/{id}/resolve")
    public void resolve(@PathVariable long id) { errors.resolve(id); }

    @PostMapping("/resolve-all")
    public Map<String, Integer> resolveAll() { return Map.of("resolved", errors.resolveAll()); }
}
