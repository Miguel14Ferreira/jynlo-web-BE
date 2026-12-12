package com.example.desporto24.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExceptionHandlingUserFacingTest {
    @Test
    void showsBusinessReasonsButNeverTechnicalDetails() {
        assertEquals("Já existe uma época ativa para esta modalidade",
                ExceptionHandling.userFacing("Já existe uma época ativa para esta modalidade", "x"));
        assertEquals("x", ExceptionHandling.userFacing("java.lang.IllegalStateException: boom", "x"));
        assertEquals("x", ExceptionHandling.userFacing("Could not resolve [Profile#1]", "x"));
        assertEquals("x", ExceptionHandling.userFacing(null, "x"));
        assertEquals("x", ExceptionHandling.userFacing("malformed", "x"));
    }

    @Test
    void invalidRequestsAre400WithAPortugueseReasonNeverA500() {
        var handler = new ExceptionHandling();
        assertEquals(400, handler.unreadableBody().getStatusCode().value());
        assertEquals(ExceptionHandling.INVALID_REQUEST_DATA, handler.unreadableBody().getBody().getMessage());
        assertEquals("O ponto de encontro deve ter uma única linha",
                ExceptionHandling.validationMessage(java.util.List.of("must not be null", "O ponto de encontro deve ter uma única linha")));
        assertEquals(ExceptionHandling.INVALID_REQUEST_DATA,
                ExceptionHandling.validationMessage(java.util.List.of("must be greater than or equal to 2")));
    }
}
