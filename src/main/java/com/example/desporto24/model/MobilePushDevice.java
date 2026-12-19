package com.example.desporto24.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

@Entity
@Table(name = "mobile_push_device", schema = "desporto24",
       uniqueConstraints = @UniqueConstraint(name = "uq_mobile_push_token",
           columnNames = "push_token"))
@Getter @Setter
public class MobilePushDevice {
    @Id
    @Column(name = "device_id", nullable = false, length = 36)
    private String deviceId;

    @Column(name = "username", nullable = false, length = 128)
    private String username;

    // Token is a delivery credential; never serialize entities in API responses.
    @Column(name = "push_token", nullable = false, length = 240)
    private String pushToken;

    @Column(name = "platform", nullable = false, length = 16)
    private String platform;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** App language on this device ("pt", "en" or "es"), used for the lock-screen text. */
    @Column(name = "language", length = 5)
    private String language;

    /** This app can ring like a phone call from a data-only push (Android, app 1.3.3+). */
    @Column(name = "call_ringer", nullable = false)
    private boolean callRinger;

    /** The app created one Android channel per kind of notification (jynlo-games, jynlo-calls…). */
    @Column(name = "notification_channels", nullable = false)
    private boolean channels;

    /** iPhone VoIP (PushKit) token: rings the native call screen through Apple directly. */
    @Column(name = "voip_token", length = 200)
    private String voipToken;
}
