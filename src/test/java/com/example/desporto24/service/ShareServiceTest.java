package com.example.desporto24.service;

import com.example.desporto24.Chat.ChatRepository;
import com.example.desporto24.model.Chat;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.service.interfaces.ChatService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ShareServiceTest {
    private final ChatRepository chats = mock(ChatRepository.class);
    private final ChatService chatService = mock(ChatService.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final PrivateGroupService groups = mock(PrivateGroupService.class);
    private final CommunityManagementService communities = mock(CommunityManagementService.class);
    private final CommunityTimelineService timeline = mock(CommunityTimelineService.class);
    private final ShareService share = new ShareService(chats, chatService, profiles, groups, communities, timeline);

    @Test
    void sendsToEveryChosenConversationAndReportsEachOne() {
        when(chatService.getChatInfo("ana", "rui")).thenReturn(null);
        when(groups.send(eq("ana"), eq(4L), any())).thenThrow(new RuntimeException("not a member"));
        var results = share.send("ana", new ShareService.SendRequest("Vê isto\nhttps://jynlosports.com/posts/9", List.of(
                new ShareService.TargetRef("direct", "rui"), new ShareService.TargetRef("private", "4"),
                new ShareService.TargetRef("community", "7"), new ShareService.TargetRef("direct", "RUI"))));
        assertThat(results).extracting(ShareService.Result::sent).containsExactly(true, false, true);
        verify(chatService, times(1)).sendMessage(any(Chat.class));
        verify(timeline).post(eq(7L), any(), contains("posts/9"), eq("ana"), isNull());
    }

    @Test
    void refusesEmptyOrTooManyTargets() {
        assertThatThrownBy(() -> share.send("ana", new ShareService.SendRequest("x", List.of())))
                .isInstanceOf(ResponseStatusException.class);
        var many = java.util.stream.IntStream.range(0, 16).mapToObj(i -> new ShareService.TargetRef("direct", "p" + i)).toList();
        assertThatThrownBy(() -> share.send("ana", new ShareService.SendRequest("x", many)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void onlyOffersPeopleTheyMayWriteTo() {
        when(chats.findConversationPeers(eq("ana"), any())).thenReturn(List.of("rui", "bloqueado"));
        when(chatService.getChatInfo("ana", "bloqueado")).thenThrow(new RuntimeException("blocked"));
        var rui = new com.example.desporto24.model.Profile();
        rui.setUsername("rui"); rui.setFullName("Rui Costa");
        when(profiles.findUserByUsernameIgnoreCase("rui")).thenReturn(java.util.Optional.of(rui));
        when(groups.list("ana")).thenReturn(List.of());
        when(communities.mine("ana")).thenReturn(List.of());
        var targets = share.targets("ana", "");
        assertThat(targets).extracting(ShareService.Target::title).containsExactly("Rui Costa");
        assertThat(targets.get(0).subtitle()).isEqualTo("@rui");
    }
}
