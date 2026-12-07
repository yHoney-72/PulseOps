
package com.pulseops.brainservice.exception;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalExceptionHandlerTest {

    @Test
    void handleUnexpectedExceptionReturnsSafeMessage() {

        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        RuntimeException exception =
                new RuntimeException("Database password leaked");

        var response = handler.handleUnexpectedException(exception);

        assertEquals(
                "INTERNAL_SERVER_ERROR",
                response.get("error")
        );

        assertEquals(
                "Something went wrong. Please try again later.",
                response.get("message")
        );
    }

    @Test
    void handleValidationExceptionReturnsValidationMessage() {

        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        var exception = mock(
                org.springframework.web.bind.MethodArgumentNotValidException.class
        );
        var bindingResult = mock(
                org.springframework.validation.BindingResult.class
        );
        var fieldError = new org.springframework.validation.FieldError(
                "incidentRequest",
                "serviceName",
                "Service name is required"
        );

        when(exception.getBindingResult()).thenReturn(bindingResult);
        when(bindingResult.getFieldErrors())
                .thenReturn(java.util.List.of(fieldError));

        var response = handler.handleValidationException(exception);

        org.junit.jupiter.api.Assertions.assertEquals(
                "VALIDATION_FAILED", response.get("error")
        );
        org.junit.jupiter.api.Assertions.assertEquals(
                "Service name is required", response.get("message")
        );
    }

}
