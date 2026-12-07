package com.pulseops.starter.diagnostics;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PulseOpsExceptionTracker {

    private final Deque<Map<String, Object>> exceptions = new ArrayDeque<>();

    public synchronized void capture(Throwable throwable) {
        if (throwable == null) {
            return;
        }
        StackTraceElement frame = findApplicationFrame(throwable);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("exceptionType", throwable.getClass().getName());
        record.put("message", throwable.getMessage());
        record.put("className", frame != null ? frame.getClassName() : "Unknown");
        record.put("methodName", frame != null ? frame.getMethodName() : "Unknown");
        record.put("lineNumber", frame != null ? frame.getLineNumber() : -1);
        record.put("timestamp", Instant.now().toString());
        exceptions.addFirst(record);
        while (exceptions.size() > 10) {
            exceptions.removeLast();
        }
    }

    public synchronized List<Map<String, Object>> getExceptions() {
        return new ArrayList<>(exceptions);
    }

    private StackTraceElement findApplicationFrame(Throwable throwable) {
        List<Throwable> causes = new ArrayList<>();
        Set<Throwable> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = throwable; cause != null && seen.add(cause); cause = cause.getCause()) {
            causes.add(cause);
        }
        for (int causeIndex = causes.size() - 1; causeIndex >= 0; causeIndex--) {
            Throwable cause = causes.get(causeIndex);
            for (StackTraceElement frame : cause.getStackTrace()) {
                if (isApplicationFrame(frame)) {
                    return frame;
                }
            }
        }
        Throwable deepest = causes.isEmpty() ? throwable : causes.get(causes.size() - 1);
        StackTraceElement[] deepestFrames = deepest.getStackTrace();
        if (deepestFrames.length > 0) {
            return deepestFrames[0];
        }
        StackTraceElement[] frames = throwable.getStackTrace();
        return frames.length > 0 ? frames[0] : null;
    }

    private static boolean isApplicationFrame(StackTraceElement frame) {
        if (frame == null || frame.getLineNumber() < 0) {
            return false;
        }
        String className = frame.getClassName();
        if (className == null || className.isBlank()
                || className.contains("$$SpringCGLIB$$")
                || className.contains("$Proxy")) {
            return false;
        }
        for (String prefix : INFRASTRUCTURE_PREFIXES) {
            if (className.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    private static final List<String> INFRASTRUCTURE_PREFIXES = List.of(
            "java.",
            "javax.",
            "jakarta.",
            "jdk.",
            "sun.",
            "com.sun.",
            "org.springframework.",
            "org.apache.",
            "org.hibernate.",
            "org.eclipse.",
            "com.fasterxml.",
            "io.micrometer.",
            "io.netty.",
            "reactor.",
            "ch.qos.logback.",
            "org.slf4j.",
            "com.pulseops.starter.");
}
