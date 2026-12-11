package com.example.desporto24.security;

import com.example.desporto24.encryption.AES;
import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PasswordHashServiceTest {

    @Mock
    private ProfileRepository profileRepository;

    private BCryptPasswordEncoder encoder;
    private PasswordHashService service;

    @BeforeEach
    void setUp() {
        encoder = new BCryptPasswordEncoder();
        service = new PasswordHashService(profileRepository, encoder);
    }

    @Test
    void matchesBcryptWithoutRewritingIt() {
        Profile profile = new Profile();
        profile.setPassword(encoder.encode("secret"));

        assertTrue(service.matchesAndUpgrade(profile, "secret"));
        verifyNoInteractions(profileRepository);
    }

    @Test
    void rejectsWrongBcryptPassword() {
        Profile profile = new Profile();
        profile.setPassword(encoder.encode("secret"));

        assertFalse(service.matchesAndUpgrade(profile, "wrong"));
        verifyNoInteractions(profileRepository);
    }

    @Test
    void upgradesLegacyAesPasswordAfterSuccessfulLogin() {
        Profile profile = new Profile();
        profile.setUserId("1234567890");
        profile.setPassword(AES.encryptString("secret", profile.getUserId()));

        assertTrue(service.matchesAndUpgrade(profile, "secret"));

        assertTrue(profile.getPassword().startsWith("$2"));
        assertTrue(encoder.matches("secret", profile.getPassword()));
        verify(profileRepository).save(profile);
    }

    @org.junit.jupiter.api.Test
    void passwordsOver72BytesGetAClearMessageAndNeverCrashTheLogin() {
        var service = new PasswordHashService(org.mockito.Mockito.mock(com.example.desporto24.repository.ProfileRepository.class),
                new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(4));
        String ok = "a".repeat(72), tooLong = "a".repeat(73), accents = "ã".repeat(40);
        org.junit.jupiter.api.Assertions.assertTrue(service.encode(ok).startsWith("$2"));
        var e = org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.encode(tooLong));
        org.junit.jupiter.api.Assertions.assertTrue(e.getReason().contains("72 caracteres"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> service.encode(accents));
        var profile = new com.example.desporto24.model.Profile();
        profile.setPassword(service.encode(ok));
        org.junit.jupiter.api.Assertions.assertFalse(service.matchesAndUpgrade(profile, tooLong));
        org.junit.jupiter.api.Assertions.assertTrue(service.matchesAndUpgrade(profile, ok));
    }
}
