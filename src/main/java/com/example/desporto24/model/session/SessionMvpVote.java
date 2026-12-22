package com.example.desporto24.model.session;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * One player's optional MVP vote for a finished game. A null candidate means the player chose
 * «Agora não», so the prompt is not shown again on any device. Votes are never shown per voter.
 */
@Entity
@Table(
        name = "session_mvp_vote",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_session_mvp_vote_session_voter",
                columnNames = {"session_id", "voter_profile_id"}
        )
)
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SessionMvpVote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "session_id", nullable = false)
    private Session session;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "voter_profile_id", nullable = false)
    private Profile voter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "candidate_profile_id")
    private Profile candidate;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
