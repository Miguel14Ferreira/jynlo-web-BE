package com.example.desporto24.controllers;

import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** The language the person uses in the web or the app, so emails can be written in it. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/profile-language")
public class ProfileLanguageController {
    private final ProfileRepository profiles;

    public record Language(String language) {}

    @PutMapping("/me")
    @Transactional
    public Language set(@RequestBody Language body, Authentication auth) {
        String language = normalise(body == null ? null : body.language());
        if (language == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idioma inválido");
        Profile me = profiles.findUserByUsernameIgnoreCase(auth.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil não encontrado"));
        if (!language.equals(me.getAppLanguage())) {
            me.setAppLanguage(language);
            profiles.save(me);
        }
        return new Language(language);
    }

    /** "pt", "en" or "es"; anything else is refused. */
    public static String normalise(String raw) {
        if (raw == null) return null;
        String value = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("pt")) return "pt";
        if (value.startsWith("en")) return "en";
        if (value.startsWith("es")) return "es";
        return null;
    }
}
