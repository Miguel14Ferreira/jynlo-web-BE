package com.example.desporto24.service;

import com.example.desporto24.email.TransactionalEmailTemplate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailServicePlainTextTest {
    @Test
    void confirmationEmailHasAReadableTextVersionWithTheLink() {
        String html = TransactionalEmailTemplate.render("pt",
                new TransactionalEmailTemplate.Text("Confirma o teu email", "Confirm your email", null),
                new TransactionalEmailTemplate.Text("Olá Ana & Rui, confirma.", "Hi, confirm.", null),
                new TransactionalEmailTemplate.Text("Confirmar email", "Confirm email", null),
                "https://jynlosports.com/login/confirm-email/abc?x=1&y=2",
                new TransactionalEmailTemplate.Text("Expira em 15 minutos.", "Expires in 15 minutes.", null));
        String text = EmailService.plainText(html);
        assertThat(text).contains("Confirma o teu email").contains("Olá Ana & Rui, confirma.")
                .contains("Confirmar email / Confirm email: https://jynlosports.com/login/confirm-email/abc?x=1&y=2")
                .contains("Expira em 15 minutos.")
                .doesNotContain("<").doesNotContain("&amp;").doesNotContain("\n\n\n");
        assertThat(EmailService.REPLY_TO).isEqualTo("geral@jynlosports.com");
    }
}
