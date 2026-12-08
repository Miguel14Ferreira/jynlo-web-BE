package com.example.desporto24.repository;

import com.example.desporto24.model.ConversationPreference;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ConversationPreferenceRepository extends JpaRepository<ConversationPreference, Long> {
    List<ConversationPreference> findByUsername(String username);
    Optional<ConversationPreference> findByUsernameAndConversationKindAndConversationKey(
        String username, String conversationKind, String conversationKey);
    long countByUsernameAndPinnedAtIsNotNull(String username);
}
