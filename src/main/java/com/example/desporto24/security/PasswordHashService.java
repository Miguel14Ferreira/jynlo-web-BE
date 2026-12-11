package com.example.desporto24.security;

import com.example.desporto24.encryption.AES;
import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Service
@RequiredArgsConstructor
public class PasswordHashService {

    private final ProfileRepository profileRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    /** BCrypt only uses the first 72 bytes, and Spring now refuses longer passwords instead of cutting them. */
    public static final int MAX_BYTES = 72;
    public static final String TOO_LONG =
            "A palavra-passe pode ter no máximo 72 caracteres (menos se tiver acentos ou emojis). Escolhe uma mais curta.";

    public static boolean tooLong(String rawPassword) {
        return rawPassword != null && rawPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
    }

    public boolean matchesAndUpgrade(Profile profile, String rawPassword) {
        String stored = profile.getPassword();
        if (stored == null || rawPassword == null) {
            return false;
        }
        // Too long to ever have been saved with BCrypt: simply a wrong password, never a server error.
        if (stored.startsWith("$2") && tooLong(rawPassword)) {
            return false;
        }
        if (stored.startsWith("$2")) {
            return passwordEncoder.matches(rawPassword, stored);
        }

        String legacy = AES.decryptString(stored, profile.getUserId());
        boolean matches = MessageDigest.isEqual(
                legacy.getBytes(StandardCharsets.UTF_8),
                rawPassword.getBytes(StandardCharsets.UTF_8)
        );
        if (matches) {
            profile.setPassword(passwordEncoder.encode(rawPassword));
            profileRepository.save(profile);
        }
        return matches;
    }

    public String encode(String rawPassword) {
        if (tooLong(rawPassword)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, TOO_LONG);
        }
        return passwordEncoder.encode(rawPassword);
    }
}
