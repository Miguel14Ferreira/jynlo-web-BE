package com.example.desporto24.service.payment;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class IbanTest {
    @Test
    void acceptsValidIbansWithSpacesAndRejectsTypos() {
        assertEquals("PT50000201231234567890154", Iban.normalise("pt50 0002 0123 1234 5678 9015 4"));
        assertEquals("DE89370400440532013000", Iban.normalise("DE89 3704 0044 0532 0130 00"));
        assertThrows(ResponseStatusException.class, () -> Iban.normalise("PT50000201231234567890155"));
        assertThrows(ResponseStatusException.class, () -> Iban.normalise("912345678"));
        assertEquals("PT50 0002 0123 1234 5678 9015 4", Iban.grouped("PT50000201231234567890154"));
    }
}
