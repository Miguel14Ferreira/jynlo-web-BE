package com.example.desporto24.model;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;
import jakarta.persistence.*;

import java.io.Serializable;
import java.time.Instant;
import java.util.*;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT;

@Entity
@Data
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@JsonInclude(NON_DEFAULT)
public class Profile implements Serializable {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    @Column(nullable = false, updatable = false)
    private Long id;
    private String userId;
    private String username;
    private String newUsername;
    private String password;
    private String fullName;
    private String nickname;
    private String dateOfBirth;
    private String address;
    private String country;
    private String location;
    private String postalCode;
    private String indicativePhone;
    private String phone;
    private String gender;
    private String email;
    private String favoriteSports;

    @Column(length = 280)
    private String bio;

    @Column(name = "skill_level", length = 32)
    private String skillLevel;

    @Column(length = 120)
    private String availability;

    private String profilePicUrl;
    @Column(name = "is_private_profile", nullable = false)
    private boolean privateProfile = false;
    private int loginAttempts;
    private Boolean NotLocked;
    private Boolean enabled;
    /** When the email was confirmed. Accounts can be used before that; creating games and receiving payments wait for it. */
    @Column(name = "email_confirmed_at")
    private java.time.Instant emailConfirmedAt;
    private Boolean MFA;
    @Column(name = "mfa_secret")
    private String mfaSecret;

    @Column(name = "google_subject", unique = true)
    private String googleSubject;

    /** Google Play / App Store automated test devices: they can use the app, but stay out of suggestions and statistics. */
    @Column(name = "review_account", nullable = false)
    private boolean reviewAccount;

    /** «Mostrar os meus jogos no perfil»: off hides the games list from everyone else. Null (older rows) = shown. */
    @Column(name = "show_games_on_profile")
    private Boolean showGamesOnProfile;

    /** Language chosen in the web or the app ("pt", "en" or "es"), for emails. Null = unknown (Portuguese + English). */
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "app_language", length = 5)
    private String appLanguage;

    /** Stable "Sign in with Apple" user id (the token's sub claim). */
    @Column(name = "apple_subject", unique = true)
    private String appleSubject;

    @Column(name = "facebook_subject", unique = true)
    private String facebookSubject;

    @Column(name = "community_creation_limit")
    private Integer communityCreationLimit;

    private String role;
    private String[] authorities;
    private String lastLoginDateDisplay;
    private String joinDateDisplay;
    private Date lastLoginDate;
    private Date joinDate;
    private Status statusId;
    private String oldEmail;
    private Boolean isFirstTimeLogin;
    private long tokenVersion;

    @Column(name = "moderation_suspended_at")
    private Instant moderationSuspendedAt;

    @Column(name = "terms_accepted_at")
    private Instant termsAcceptedAt;

    @Column(name = "terms_version", length = 32)
    private String termsVersion;

    @Column(name = "privacy_version", length = 32)
    private String privacyVersion;

    public Profile(String username, String password) {
        this.username = username;
        this.password = password;
    }

    public Profile(String username, String newUsername, String password) {
        this.username = username;
        this.newUsername = newUsername;
        this.password = password;
    }

    public Profile(String username, String password, String fullName, String dateOfBirth, String address, String country, String location, String postalCode, String indicativePhone, String phone, String gender, String email, String favoriteSports) {
        this.username = username;
        this.password = password;
        this.fullName = fullName;
        this.dateOfBirth = dateOfBirth;
        this.address = address;
        this.country = country;
        this.location = location;
        this.postalCode = postalCode;
        this.indicativePhone = indicativePhone;
        this.phone = phone;
        this.gender = gender;
        this.email = email;
        this.favoriteSports = favoriteSports;
    }

    public Profile(String fullName, String dateOfBirth, String address, String country, String location, String postalCode, String indicativePhone, String phone, String gender, String email, String favoriteSports, Boolean MFA) {
        this.fullName = fullName;
        this.dateOfBirth = dateOfBirth;
        this.address = address;
        this.country = country;
        this.location = location;
        this.postalCode = postalCode;
        this.indicativePhone = indicativePhone;
        this.phone = phone;
        this.gender = gender;
        this.email = email;
        this.favoriteSports = favoriteSports;
        this.MFA = MFA;
    }

    public Profile(String email) {
        this.email = email;
    }
}