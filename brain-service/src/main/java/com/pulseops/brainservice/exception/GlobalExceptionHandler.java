package com.pulseops.brainservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(AiProviderException.class)
    public org.springframework.http.ResponseEntity<Map<String, String>> handleAiProviderException(
            AiProviderException ex) {
        HttpStatus status = switch (ex.getKind()) {
            case AUTHENTICATION -> HttpStatus.BAD_GATEWAY;
            case RATE_LIMIT -> HttpStatus.TOO_MANY_REQUESTS;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case CONNECTION, INVALID_RESPONSE, UNSUPPORTED -> HttpStatus.BAD_GATEWAY;
            case DISABLED -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return org.springframework.http.ResponseEntity.status(status)
                .body(Map.of("error", ex.getKind().name(), "message", ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> handleValidationException(
            MethodArgumentNotValidException ex) {

        String message = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> error.getDefaultMessage())
                .findFirst()
                .orElse("Invalid request");

        return Map.of("error", "VALIDATION_FAILED","message", message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> handleUnreadableRequestBody(
            HttpMessageNotReadableException ex) {
        return Map.of(
                "error", "INVALID_REQUEST",
                "message", "Request body is missing or malformed.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    public Map<String, String> handleUnsupportedMediaType(
            HttpMediaTypeNotSupportedException ex) {
        return Map.of(
                "error", "UNSUPPORTED_MEDIA_TYPE",
                "message", "Content-Type must be application/json.");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public Map<String, String> handleUnexpectedException(Exception ex) {

        return Map.of("error", "INTERNAL_SERVER_ERROR","message", "Something went wrong. Please try again later.");
    }

}