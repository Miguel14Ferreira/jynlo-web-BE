package com.example.desporto24.service;

import com.maxmind.geoip2.DatabaseReader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class LoginLocationServiceTest {
    @AfterEach
    void clear() {
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.clearSynchronization();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void neverWritesInsideTheSignInTransactionSoANewAccountCannotAbortIt() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LoginLocationService service = new LoginLocationService(jdbc);
        ReflectionTestUtils.setField(service, "reader", mock(DatabaseReader.class));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("CF-Connecting-IP", "8.8.8.8");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        TransactionSynchronizationManager.initSynchronization();

        service.recordCurrentLogin(42L);

        verifyNoInteractions(jdbc);
        assertEquals(1, TransactionSynchronizationManager.getSynchronizations().size());
        TransactionSynchronization after = TransactionSynchronizationManager.getSynchronizations().get(0);
        after.afterCommit(); // the mocked reader returns no city: the write is skipped quietly, without throwing
    }
}
