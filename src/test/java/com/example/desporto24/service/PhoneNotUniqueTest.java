package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The phone number is optional and never confirmed by SMS: several accounts may share one.
 * No sign-up flow or profile change may refuse it (it also told anyone which numbers have an account).
 */
class PhoneNotUniqueTest {
    @Test
    void noSignUpOrProfileChangeRefusesARepeatedPhone() throws Exception {
        String base = "src/main/java/com/example/desporto24/service/";
        for (String file : new String[] {"GoogleAuthenticationService.java", "AppleAuthenticationService.java",
                "FacebookAuthenticationService.java", "impl/ProfileServiceImpl.java"}) {
            String source = Files.readString(Path.of(base + file));
            assertFalse(source.contains("PHONE_ALREADY_REGISTRED"), file);
            assertFalse(source.contains("validatePhoneAvailability"), file);
        }
    }
}
