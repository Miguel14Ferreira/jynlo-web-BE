package com.example.desporto24.email;

import com.example.desporto24.controllers.ProfileLanguageController;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TransactionalEmailLanguageTest {
    private final TransactionalEmailTemplate.Text title = new TransactionalEmailTemplate.Text("Confirma o teu email", "Confirm your email", "Confirma tu email");
    private final TransactionalEmailTemplate.Text body = new TransactionalEmailTemplate.Text("Olá", "Hi", "Hola");
    private final TransactionalEmailTemplate.Text action = new TransactionalEmailTemplate.Text("Confirmar email", "Confirm email", "Confirmar email");
    private final TransactionalEmailTemplate.Text footer = new TransactionalEmailTemplate.Text("Rodapé", "Footer", "Pie");

    @Test
    void portugueseAndUnknownKeepPortugueseWithEnglishBelow() {
        for (String language : new String[]{null, "pt", "fr"}) {
            String html = TransactionalEmailTemplate.render(language, title, body, action, "https://jynlosports.com/x", footer);
            assertTrue(html.contains("Confirma o teu email") && html.contains("Confirm your email"));
            assertTrue(html.contains("Confirmar email / Confirm email"));
            assertFalse(html.contains("Hola"));
            assertEquals("Confirma o teu email | Confirm your email — Jynlo", TransactionalEmailTemplate.subject(language, title));
        }
    }

    @Test
    void spanishAndEnglishRecipientsGetOnlyTheirLanguage() {
        String es = TransactionalEmailTemplate.render("es", title, body, action, "https://jynlosports.com/x", footer);
        assertTrue(es.contains("lang=\"es\"") && es.contains("Confirma tu email") && es.contains("Hola") && es.contains("Pie"));
        assertFalse(es.contains("Confirm your email") || es.contains("Olá"));
        assertEquals("Confirma tu email — Jynlo", TransactionalEmailTemplate.subject("es", title));

        String en = TransactionalEmailTemplate.render("en", title, body, action, "https://jynlosports.com/x", footer);
        assertTrue(en.contains("Confirm your email") && en.contains("Hi"));
        assertFalse(en.contains("Olá") || en.contains("Hola"));
        assertEquals("Confirm your email — Jynlo", TransactionalEmailTemplate.subject("en", title));
    }

    @Test
    void escapesTextAndOnlyAcceptsKnownLanguages() {
        String html = TransactionalEmailTemplate.render("es", title,
                new TransactionalEmailTemplate.Text("x", "x", "<b>@ana</b>"), action, "https://jynlosports.com/x", footer);
        assertTrue(html.contains("&lt;b&gt;@ana&lt;/b&gt;"));
        assertEquals("es", ProfileLanguageController.normalise("es-ES"));
        assertEquals("pt", ProfileLanguageController.normalise("PT"));
        assertNull(ProfileLanguageController.normalise("fr"));
        assertNull(ProfileLanguageController.normalise(null));
    }
}
