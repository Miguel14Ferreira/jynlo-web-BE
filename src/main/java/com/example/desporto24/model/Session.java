package com.example.desporto24.model;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionOutcome;
import com.example.desporto24.enumeration.SessionProblemType;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.venue.Venue;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;

import jakarta.persistence.*;
import lombok.experimental.SuperBuilder;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Date;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT;

@Data
@Entity
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@JsonInclude(NON_DEFAULT)
@jakarta.persistence.EntityListeners(com.example.desporto24.websocket.SessionLiveEntityListener.class)
public class Session {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    @Column(nullable = false, updatable = false)
    private Long id;
    private String userId;
    private String sport;
    private String username;
    private String players;
    private Date gameDate;
    private String city;
    private String address;
    /** Organiser-provided exact Google Maps destination; never exposed before location access. */
    @Column(name = "google_maps_url", length = 512)
    private String googleMapsUrl;
    /** True only when the stored GPS pin was resolved from this exact Maps URL. */
    @Column(name = "google_maps_pin_verified")
    private Boolean googleMapsPinVerified;

    /** Public game away from a catalogue venue: the organiser chose to show the exact address to everyone. */
    @Column(name = "show_address_publicly")
    private Boolean showAddressPublicly;
    /** Public, optional session overview. Never used for confidential arrival instructions. */
    @Column(name = "description", length = 1000)
    private String description;
    /** Optional arrival instructions, visible only after the player joins. */
    @Column(name = "meeting_point_instructions", length = 240)
    private String meetingPointInstructions;
    /** Public Airsoft format, separate from private arrival instructions. */
    @Enumerated(EnumType.STRING)
    @Column(name = "airsoft_game_type", length = 24)
    private com.example.desporto24.enumeration.AirsoftGameType airsoftGameType;
    private String price;
    private String password;
    private Boolean privateGame;
    private String gamePhoto;
    private Boolean enabled;
    private Date created_at;

    @Enumerated(EnumType.STRING)
    @Column(name = "play_format", length = 16)
    private com.example.desporto24.enumeration.SessionPlayFormat playFormat;

    /** Level the session is aimed at; null = all levels welcome. */
    @Enumerated(EnumType.STRING)
    @Column(name = "skill_level", length = 16)
    private com.example.desporto24.enumeration.SessionSkillLevel skillLevel;

    /** Read-only: whether the organiser marked the court as booked (session_court_booking). */
    @org.hibernate.annotations.Formula("(select b.booked from session_court_booking b where b.session_id = id)")
    private Boolean courtBooked;

    @Column(name = "max_participants")
    private Integer maxParticipants;
    
    /** Minimum required for a playable activity; legacy rows use sport defaults. */
    @Column(name = "min_participants")
    private Integer minParticipants;

    // Counts confirmed people without a Jynlo membership. The creator is already an ACTIVE participant.
    @Builder.Default
    @Column(name = "external_confirmed_participants", nullable = false)
    private Integer externalConfirmedParticipants = 0;

    /** SHA-256 digest of a one-time issued 256-bit WhatsApp sharing token. */
    @Column(name="guest_link_hash",length=64)
    private String guestLinkHash;
    /** The current invitation link secret, so the organiser can share it again without replacing it. */
    @Column(name="guest_link_token",length=64)
    private String guestLinkToken;

    /** Organiser's choice: only players with a Jynlo account may join (no guests without an account). */
    @Column(name="accounts_only",nullable=false)
    private boolean accountsOnly;
    /** Random link secret for the public "equipas" page shared on WhatsApp (names and teams only). */
    @Column(name="teams_share_token",length=64)
    private String teamsShareToken;

    @Column(name = "price_amount", precision = 10, scale = 2)
    private BigDecimal priceAmount;

    @Column(name = "password_hash")
    private String passwordHash;

    private Double latitude;
    private Double longitude;

    @Enumerated(EnumType.STRING)
    private SessionStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome")
    private SessionOutcome outcome;

    @Enumerated(EnumType.STRING)
    @Column(name = "problem_type")
    private SessionProblemType problemType;

    @Column(name = "problem_details", length = 500)
    private String problemDetails;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "post_game_review_reminder_sent_at")
    private Instant postGameReviewReminderSentAt;

    /** Set once when the pre-game reminder (in-app + optional email) is sent. */
    @Column(name = "pre_game_reminder_sent_at")
    private Instant preGameReminderSentAt;

    /** Set once when "new game near you" alerts were considered for this session. */
    @Column(name = "nearby_alerts_processed_at")
    private Instant nearbyAlertsProcessedAt;

    /** Set once when the optional MVP vote closed and its winner (if any) was copied to the community round. */
    @Column(name = "mvp_settled_at")
    private Instant mvpSettledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience")
    private SessionAudience audience;
    @ManyToOne
    @JoinColumn(nullable = false,
            name = "perfil_id")
    private Profile profile;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "community_id")
    private Community community;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "venue_id")
    private Venue venue;

    /** Explicit opt-in: the game counts towards this specific season after an
     * administrator confirms its result. Unset for ordinary sessions. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_competition_id")
    private com.example.desporto24.model.community.CommunitySeason seasonCompetition;

    @Enumerated(EnumType.STRING)
    @Column(name = "registration_opening_mode", length = 16)
    private com.example.desporto24.enumeration.RegistrationOpeningMode registrationOpeningMode;

    @Column(name = "registration_opens_at")
    private Instant registrationOpensAt;

    /** When members were told that a manual or scheduled call-up opened (null = not yet). */
    @Column(name = "registration_open_announced_at")
    private Instant registrationOpenAnnouncedAt;

    @Column(name = "recurrence_series_id", length = 36)
    private String recurrenceSeriesId;

    public Session(String username, String desporto, String jogadores, Date datadejogo, String localidade, Boolean privado, String morada, String preco, String password) {
        this.username = username;
        this.sport = desporto;
        this.players = jogadores;
        this.gameDate = datadejogo;
        this.city = localidade;
        this.privateGame = privado;
        this.address = morada;
        this.price = preco;
        this.password = password;
    }
}
