package com.pulseops.starter.logging;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.LoggingEvent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

class PulseOpsLogBufferAppenderTest {

    @Test
    void retainsBoundedLatestLogLines() {
        PulseOpsLogBufferAppender appender = new PulseOpsLogBufferAppender(2);
        appender.start();

        appender.append(event("first"));
        appender.append(event("second"));
        appender.append(event("third"));

        assertEquals(List.of("second", "third"), appender.getLatestLines(5));
        assertEquals(List.of("third"), appender.getLatestLines(1));
    }

    @Test
    void skipsAttachmentSafelyWhenRootLoggerIsNotLogback() {
        PulseOpsLogBufferAppender appender = new PulseOpsLogBufferAppender(10);

        assertDoesNotThrow(() -> appender.attachToRootLogger(NOPLogger.NOP_LOGGER));
        assertDoesNotThrow(() -> appender.attachToRootLogger(null));
    }

    private static LoggingEvent event(String message) {
        LoggingEvent loggingEvent = new LoggingEvent();
        loggingEvent.setLevel(Level.INFO);
        loggingEvent.setMessage(message);
        return loggingEvent;
    }
}
