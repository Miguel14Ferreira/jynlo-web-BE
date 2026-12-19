package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Accounts can be used right after sign-up; the email is confirmed later. Creating games and
 * receiving payments wait for the confirmation, so a fake address cannot organise or collect money.
 */
@Service
public class EmailConfirmationService {
    private final ProfileRepository profiles;

    public EmailConfirmationService(ProfileRepository profiles) {
        this.profiles = profiles;
    }

    public record Status(boolean confirmed, String email) {}

    public Status status(String username) {
        Profile p = profiles.findUserByUsername(username).orElse(null);
        if (p == null) return new Status(true, null);
        return new Status(p.getEmailConfirmedAt() != null, p.getEmail());
    }

    public void requireConfirmed(String username, String toDo) {
        Profile p = profiles.findUserByUsername(username).orElse(null);
        if (p != null && p.getEmailConfirmedAt() == null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Confirma o teu email para " + toDo + ". Enviámos-te um link quando criaste a conta (podes pedir outro).");
    }
}
