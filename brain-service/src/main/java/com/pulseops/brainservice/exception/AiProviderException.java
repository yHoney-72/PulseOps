package com.pulseops.brainservice.exception;

public class AiProviderException extends RuntimeException {
    public enum Kind { AUTHENTICATION, RATE_LIMIT, CONNECTION, TIMEOUT, INVALID_RESPONSE, UNSUPPORTED, DISABLED }

    private final Kind kind;

    public AiProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AiProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
