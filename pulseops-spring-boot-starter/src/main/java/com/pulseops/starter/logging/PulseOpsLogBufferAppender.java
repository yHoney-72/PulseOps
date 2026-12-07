package com.pulseops.starter.logging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.slf4j.LoggerFactory;

public class PulseOpsLogBufferAppender extends AppenderBase<ILoggingEvent> {

    private final ConcurrentLinkedDeque<String> buffer = new ConcurrentLinkedDeque<>();
    private final int logBufferSize;

    public PulseOpsLogBufferAppender(int logBufferSize) {
        this.logBufferSize = Math.max(1, logBufferSize);
        setName("PULSEOPS_LOG_BUFFER");
    }

    @Override
    protected synchronized void append(ILoggingEvent event) {
        String line = event.getFormattedMessage();
        if (line == null) {
            return;
        }
        buffer.addLast(line);
        while (buffer.size() > logBufferSize) {
            buffer.removeFirst();
        }
    }

    public synchronized List<String> getLatestLines(int lines) {
        int count = Math.max(0, lines);
        if (count == 0) {
            return List.of();
        }
        List<String> snapshot = new ArrayList<>(buffer);
        int start = Math.max(0, snapshot.size() - count);
        return new ArrayList<>(snapshot.subList(start, snapshot.size()));
    }

    public void attachToRootLogger() {
        attachToRootLogger(LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME));
    }

    void attachToRootLogger(org.slf4j.Logger rootLogger) {
        if (!(rootLogger instanceof Logger root)) {
            LoggerFactory.getLogger(PulseOpsLogBufferAppender.class)
                    .warn("PulseOps log buffer appender requires Logback; skipping attachment for {}",
                            rootLogger == null ? "null" : rootLogger.getClass().getName());
            return;
        }
        if (!isStarted()) {
            start();
        }
        if (!root.isAttached(this)) {
            root.addAppender(this);
        }
    }
}
