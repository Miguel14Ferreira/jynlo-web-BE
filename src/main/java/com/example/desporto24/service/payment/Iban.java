package com.example.desporto24.service.payment;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.util.Locale;

/** IBAN for "transferência bancária (fora da app)": normalised and checked (ISO 13616 mod-97). */
public final class Iban {
    private Iban() {}

    public static String normalise(String raw) {
        String iban = raw == null ? "" : raw.replaceAll("[\\s.-]", "").toUpperCase(Locale.ROOT);
        if (!iban.matches("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}") || !valid(iban)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "IBAN inválido. Confirma se o copiaste bem.");
        }
        return iban;
    }

    static boolean valid(String iban) {
        String moved = iban.substring(4) + iban.substring(0, 4);
        StringBuilder digits = new StringBuilder();
        for (char c : moved.toCharArray()) digits.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
        return new BigInteger(digits.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    public static String holder(String raw) {
        String name = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (name.length() < 2 || name.length() > 70 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Indica o nome do titular da conta.");
        }
        return name;
    }

    /** "PT50 0002 0123 ..." for reading and copying. */
    public static String grouped(String iban) {
        return iban == null ? null : iban.replaceAll("(.{4})(?!$)", "$1 ");
    }
}
