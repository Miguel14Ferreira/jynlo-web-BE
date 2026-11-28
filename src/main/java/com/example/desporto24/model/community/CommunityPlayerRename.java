package com.example.desporto24.model.community;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Who changed which table name, so admins can see and undo it. Points and history are untouched. */
@Entity
@Table(name = "community_player_rename")
@Getter
@Setter
public class CommunityPlayerRename {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "community_id", nullable = false)
    private Long communityId;
    @Column(name = "community_player_id", nullable = false)
    private Long communityPlayerId;
    @Column(name = "old_name", nullable = false, length = 120)
    private String oldName;
    @Column(name = "new_name", nullable = false, length = 120)
    private String newName;
    @Column(name = "changed_by", nullable = false, length = 120)
    private String changedBy;
    @Column(name = "by_admin", nullable = false)
    private boolean byAdmin;
    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;
}
