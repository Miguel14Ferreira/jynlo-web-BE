package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.chat.DirectReadReceiptResponse;
import com.example.desporto24.model.dto.chat.InboxReadRequest;
import com.example.desporto24.model.dto.chat.InboxRequest;
import com.example.desporto24.model.dto.chat.InboxSummaryResponse;
import com.example.desporto24.service.InboxSummaryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/messages/inbox")
public class InboxController {
    private final InboxSummaryService service;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.ConversationNotificationMuteService viewingMutes;

    @PostMapping("/summaries")
    public List<InboxSummaryResponse> summaries(
            @RequestBody @Valid InboxRequest request, Authentication authentication) {
        return service.summaries(authentication.getName(), request);
    }

    /** Total unread messages for the Messages badge (muted conversations excluded). */
    @GetMapping("/unread-count")
    public java.util.Map<String, Long> unreadCount(Authentication authentication) {
        return java.util.Map.of("total", service.unreadTotal(authentication.getName()));
    }

    @GetMapping("/direct/{peer}/receipt")
    public DirectReadReceiptResponse directReadReceipt(
            @PathVariable String peer, Authentication authentication) {
        return service.peerDirectReadReceipt(authentication.getName(), peer);
    }

    public record ViewingRequest(String kind, String id, Boolean open) {}

    /** The client says which conversation is on screen, so no alerts are created for it. */
    @PutMapping("/viewing")
    public org.springframework.http.ResponseEntity<Void> viewing(
            @RequestBody ViewingRequest request, Authentication authentication) {
        if (viewingMutes != null && request != null)
            viewingMutes.markViewing(authentication.getName(), request.kind(), request.id(),
                    !Boolean.FALSE.equals(request.open()));
        return org.springframework.http.ResponseEntity.noContent().build();
    }

    @PutMapping("/read")
    public InboxSummaryResponse markRead(
            @RequestBody @Valid InboxReadRequest request, Authentication authentication) {
        InboxSummaryResponse response = service.markRead(authentication.getName(), request);
        if (preferences != null) preferences.clearUnreadMark(authentication.getName(), request.kind(), request.id());
        return response;
    }

    /**
     * «Marcar todas como lidas» in one request. The app used to send one request per conversation, all at once,
     * which made every other request wait for seconds; here they run one after the other on the server.
     */
    @PutMapping("/read-all")
    public java.util.Map<String, Integer> markAllRead(
            @RequestBody List<@Valid InboxReadRequest> requests, Authentication authentication) {
        if (requests == null || requests.isEmpty()) return java.util.Map.of("marked", 0);
        if (requests.size() > 200)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,
                    "Demasiadas conversas de uma vez.");
        int marked = 0;
        for (InboxReadRequest request : requests) {
            try {
                markRead(request, authentication);
                marked++;
            } catch (RuntimeException skipped) {
                // One conversation that is gone or no longer accessible must not stop the others.
            }
        }
        return java.util.Map.of("marked", marked);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.ConversationPreferenceService preferences;

    /** WhatsApp-style list choices of the signed-in user: pinned, archived, deleted for me, marked unread. */
    @GetMapping("/preferences")
    public List<com.example.desporto24.service.ConversationPreferenceService.Preference> preferences(Authentication authentication) {
        return preferences == null ? List.of() : preferences.list(authentication.getName());
    }

    @PutMapping("/preferences")
    public com.example.desporto24.service.ConversationPreferenceService.Preference updatePreference(
            @RequestBody com.example.desporto24.service.ConversationPreferenceService.Change change,
            Authentication authentication) {
        if (preferences == null)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
        return preferences.update(authentication.getName(), change);
    }
}
