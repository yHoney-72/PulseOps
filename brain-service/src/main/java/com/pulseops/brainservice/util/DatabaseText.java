package com.pulseops.brainservice.util;

public final class DatabaseText {

    public static final int TEXT_LIMIT = 32_000;
    public static final int VARCHAR_LIMIT = 255;

    private DatabaseText() {
    }

    public static String limit(String value, int maximumLength) {
        if (value == null || value.length() <= maximumLength) {
            return value;
        }
        return value.substring(0, maximumLength);
    }
}
