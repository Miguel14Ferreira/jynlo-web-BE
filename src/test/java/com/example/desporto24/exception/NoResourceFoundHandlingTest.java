package com.example.desporto24.exception;

import com.example.desporto24.service.clienterror.ErrorLogService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Bots probing paths that don't exist get a 404 and never land in the daily error digest. */
class NoResourceFoundHandlingTest {

    /** A checked failure that no specific handler maps, so it reaches the generic 500 handler. */
    static class Boom extends Exception {
        Boom() { super("real failure"); }
    }

    @RestController
    static class Fixture {
        @GetMapping("/swagger-ui/")
        void missing() throws NoResourceFoundException {
            throw mock(NoResourceFoundException.class);
        }

        @GetMapping("/test/boom")
        void boom() throws Boom {
            throw new Boom();
        }
    }

    private MockMvc mvc(ErrorLogService errorLog) {
        ExceptionHandling handling = new ExceptionHandling();
        ReflectionTestUtils.setField(handling, "errorLog", errorLog);
        return MockMvcBuilders.standaloneSetup(new Fixture()).setControllerAdvice(handling).build();
    }

    @Test
    void missingPathReturns404AndIsNotRecorded() throws Exception {
        ErrorLogService errorLog = mock(ErrorLogService.class);
        mvc(errorLog).perform(get("/swagger-ui/"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.httpStatusCode").value(404));
        verify(errorLog, never()).recordServer(any(), any());
    }

    @Test
    void realFailureIsStillRecorded() throws Exception {
        ErrorLogService errorLog = mock(ErrorLogService.class);
        mvc(errorLog).perform(get("/test/boom")).andExpect(status().isInternalServerError());
        verify(errorLog).recordServer(any(Boom.class), eq("/test/boom"));
    }
}
