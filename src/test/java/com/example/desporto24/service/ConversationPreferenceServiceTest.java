package com.example.desporto24.service;

import com.example.desporto24.model.ConversationPreference;
import com.example.desporto24.repository.ConversationPreferenceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;
import java.time.Instant;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConversationPreferenceServiceTest {
    @Mock ConversationPreferenceRepository repository;
    @InjectMocks ConversationPreferenceService service;

    private ConversationPreference row(String kind, String key) {
        var row = new ConversationPreference();
        row.setUsername("bea");
        row.setConversationKind(kind);
        row.setConversationKey(key);
        return row;
    }

    @Test void pinsAtMostThreeConversations() {
        when(repository.findByUsernameAndConversationKindAndConversationKey("bea", "direct", "ana")).thenReturn(Optional.empty());
        when(repository.countByUsernameAndPinnedAtIsNotNull("bea")).thenReturn(3L);
        var change = new ConversationPreferenceService.Change("direct", "Ana", true, null, null, null);
        assertThrows(ResponseStatusException.class, () -> service.update("Bea", change));
        verify(repository, never()).save(any());
    }

    @Test void pinningUnarchivesAndArchivingUnpins() {
        var stored = row("community", "21");
        stored.setArchivedAt(Instant.now());
        when(repository.findByUsernameAndConversationKindAndConversationKey("bea", "community", "21")).thenReturn(Optional.of(stored));
        when(repository.countByUsernameAndPinnedAtIsNotNull("bea")).thenReturn(0L);
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var pinned = service.update("bea", new ConversationPreferenceService.Change("community", "21", true, null, null, null));
        assertNotNull(pinned.pinnedAt());
        assertNull(pinned.archivedAt());
        var archived = service.update("bea", new ConversationPreferenceService.Change("community", "21", null, true, null, null));
        assertNull(archived.pinnedAt());
        assertNotNull(archived.archivedAt());
    }

    @Test void deleteForMeOnlyForPrivateChatsAndResetsTheRest() {
        assertThrows(ResponseStatusException.class, () ->
            service.update("bea", new ConversationPreferenceService.Change("community", "21", null, null, true, null)));
        var stored = row("direct", "ana");
        stored.setPinnedAt(Instant.now());
        stored.setMarkedUnread(true);
        when(repository.findByUsernameAndConversationKindAndConversationKey("bea", "direct", "ana")).thenReturn(Optional.of(stored));
        when(repository.save(any())).thenAnswer(call -> call.getArgument(0));
        var cleared = service.update("bea", new ConversationPreferenceService.Change("direct", "ana", null, null, true, null));
        assertNotNull(cleared.clearedAt());
        assertNull(cleared.pinnedAt());
        assertFalse(cleared.markedUnread());
        assertEquals(Optional.of(cleared.clearedAt()), service.clearedAt("BEA", "direct", "Ana"));
    }

    @Test void openingTheChatClearsTheManualUnreadMark() {
        var stored = row("direct", "ana");
        stored.setMarkedUnread(true);
        when(repository.findByUsernameAndConversationKindAndConversationKey("bea", "direct", "ana")).thenReturn(Optional.of(stored));
        service.clearUnreadMark("bea", "direct", "ana");
        assertFalse(stored.isMarkedUnread());
        verify(repository).save(stored);
    }
}
