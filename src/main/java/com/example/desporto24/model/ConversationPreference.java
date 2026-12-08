package com.example.desporto24.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

/** Per-user list choices for one conversation (WhatsApp style): pinned, archived, deleted for me, marked unread. */
@Entity
@Table(name = "conversation_preference", schema = "desporto24",
       uniqueConstraints = @UniqueConstraint(name = "uq_conversation_preference",
           columnNames = {"username", "conversation_kind", "conversation_key"}))
@Getter @Setter
public class ConversationPreference {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 255)
    private String username;

    @Column(name = "conversation_kind", nullable = false, length = 16)
    private String conversationKind;

    @Column(name = "conversation_key", nullable = false, length = 128)
    private String conversationKey;

    @Column(name = "pinned_at")
    private Instant pinnedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    /** "Apagar para mim": history up to this moment is hidden for this user only. */
    @Column(name = "cleared_at")
    private Instant clearedAt;

    @Column(name = "marked_unread", nullable = false)
    private boolean markedUnread;
}
