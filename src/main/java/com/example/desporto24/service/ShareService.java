package com.example.desporto24.service;

import com.example.desporto24.Chat.ChatRepository;
import com.example.desporto24.model.Chat;
import com.example.desporto24.model.dto.community.CommunityResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.service.interfaces.ChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * «Partilhar»: where a post (or any link) can be sent, and sending it to several of them at once.
 * Targets are only conversations the person already has: direct chats (access rechecked), their private
 * groups and their communities. Each send goes through the normal chat services, so every permission,
 * block and limit still applies; one failure never stops the others.
 */
@Service
@RequiredArgsConstructor
public class ShareService {
    static final int MAX_TARGETS = 15;
    static final int MAX_TEXT = 1500;

    private final ChatRepository chats;
    private final ChatService chatService;
    private final ProfileRepository profiles;
    private final PrivateGroupService groups;
    private final CommunityManagementService communities;
    private final CommunityTimelineService timeline;

    public record Target(String kind, String id, String title, String subtitle, String photoUrl) {}
    public record TargetRef(String kind, String id) {}
    public record SendRequest(String text, List<TargetRef> targets) {}
    public record Result(String kind, String id, boolean sent, String error) {}

    public List<Target> targets(String actor, String q) {
        String term = q == null ? "" : q.trim().replaceFirst("^@", "").toLowerCase(Locale.ROOT);
        List<Target> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String peer : chats.findConversationPeers(actor, PageRequest.of(0, 60))) {
            if (peer == null || !seen.add(peer.toLowerCase(Locale.ROOT))) continue;
            Target t = person(actor, peer);
            if (t != null && matches(t, term)) out.add(t);
            if (out.size() >= 25) break;
        }
        // Someone typed exactly: offered if a chat with them is allowed.
        if (term.length() >= 2 && term.matches("[a-z0-9_.-]{2,40}") && !seen.contains(term)) {
            Target t = person(actor, term);
            if (t != null) out.add(0, t);
        }
        try {
            for (var g : groups.list(actor)) {
                Target t = new Target("private", String.valueOf(g.id()), g.title(),
                        g.members() == null ? "Grupo" : g.members().size() + " pessoas", g.photoUrl());
                if (matches(t, term)) out.add(t);
            }
        } catch (RuntimeException ignored) { }
        try {
            for (CommunityResponse c : communities.mine(actor)) {
                Target t = new Target("community", String.valueOf(c.id()), c.name(), "Comunidade", c.photoUrl());
                if (matches(t, term)) out.add(t);
            }
        } catch (RuntimeException ignored) { }
        return out;
    }

    public List<Result> send(String actor, SendRequest request) {
        String text = request == null || request.text() == null ? "" : request.text().trim();
        if (text.isEmpty()) throw bad("Mensagem vazia.");
        if (text.length() > MAX_TEXT) throw bad("Mensagem demasiado longa.");
        List<TargetRef> targets = request.targets() == null ? List.of() : request.targets();
        if (targets.isEmpty()) throw bad("Escolhe pelo menos uma conversa.");
        if (targets.size() > MAX_TARGETS) throw bad("Podes enviar a até " + MAX_TARGETS + " conversas de cada vez.");
        ChatPoll.reject(text);
        List<Result> results = new ArrayList<>();
        Set<String> done = new HashSet<>();
        for (TargetRef ref : targets) {
            if (ref == null || ref.kind() == null || ref.id() == null) continue;
            String key = ref.kind() + ":" + ref.id().toLowerCase(Locale.ROOT);
            if (!done.add(key)) continue;
            try {
                switch (ref.kind()) {
                    case "direct" -> {
                        chatService.getChatInfo(actor, ref.id());
                        Chat chat = new Chat();
                        chat.setUsername1(actor);
                        chat.setUsername2(ref.id());
                        chat.setText(text);
                        chatService.sendMessage(chat);
                    }
                    case "private" -> groups.send(actor, Long.parseLong(ref.id()), new PrivateGroupService.SendRequest(text, null));
                    case "community" -> timeline.post(Long.parseLong(ref.id()),
                            com.example.desporto24.model.community.CommunityTimelineEntry.Kind.CHAT, text, actor, null);
                    default -> throw bad("Conversa inválida.");
                }
                results.add(new Result(ref.kind(), ref.id(), true, null));
            } catch (RuntimeException e) {
                results.add(new Result(ref.kind(), ref.id(), false, "Não foi possível enviar para esta conversa."));
            }
        }
        return results;
    }

    private Target person(String actor, String username) {
        if (username.equalsIgnoreCase(actor)) return null;
        try { chatService.getChatInfo(actor, username); } catch (RuntimeException notAllowed) { return null; }
        return profiles.findUserByUsernameIgnoreCase(username).map(p -> {
            String name = firstNonBlank(p.getFullName(), p.getNickname(), p.getUsername());
            return new Target("direct", p.getUsername(), name, "@" + p.getUsername(), p.getProfilePicUrl());
        }).orElse(null);
    }

    private static boolean matches(Target t, String term) {
        if (term.isEmpty()) return true;
        return (t.title() != null && t.title().toLowerCase(Locale.ROOT).contains(term))
                || (t.subtitle() != null && t.subtitle().toLowerCase(Locale.ROOT).contains(term))
                || ("direct".equals(t.kind()) && t.id().toLowerCase(Locale.ROOT).contains(term));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v.strip();
        return "";
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
