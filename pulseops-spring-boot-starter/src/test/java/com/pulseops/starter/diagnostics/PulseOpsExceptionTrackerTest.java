package com.pulseops.starter.diagnostics;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PulseOpsExceptionTrackerTest {

    @Test
    void capturesRootCauseApplicationFrameBeforeWrapperFrame() {
        RuntimeException rootCause = new RuntimeException("root failure");
        rootCause.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "com.pulseops.paymentservice.PaymentController",
                        "calculateProcessingFee", "PaymentController.java", 42)
        });
        RuntimeException wrapper = new RuntimeException("request failed", rootCause);
        wrapper.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "com.pulseops.brainservice.FrameworkAdapter",
                        "invoke", "FrameworkAdapter.java", 17)
        });
        PulseOpsExceptionTracker tracker = new PulseOpsExceptionTracker();

        tracker.capture(wrapper);

        List<java.util.Map<String, Object>> captured = tracker.getExceptions();
        assertEquals("com.pulseops.paymentservice.PaymentController",
                captured.get(0).get("className"));
        assertEquals(42, captured.get(0).get("lineNumber"));
    }

    @Test
    void capturesExternalApplicationPackageFrameBeyondStarterAndFrameworkFrames() {
        RuntimeException rootCause = new RuntimeException("billing calculation failed");
        rootCause.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "java.lang.IllegalStateException",
                        "<init>", "IllegalStateException.java", 55),
                new StackTraceElement(
                        "com.acme.billing.BillingService",
                        "chargeCustomer", "BillingService.java", 88)
        });
        RuntimeException wrapper = new RuntimeException("dispatch failure", rootCause);
        wrapper.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "com.pulseops.starter.chaos.PulseOpsChaosFilter",
                        "doFilterInternal", "PulseOpsChaosFilter.java", 44),
                new StackTraceElement(
                        "org.springframework.web.servlet.FrameworkServlet",
                        "service", "FrameworkServlet.java", 885)
        });
        PulseOpsExceptionTracker tracker = new PulseOpsExceptionTracker();

        tracker.capture(wrapper);

        List<java.util.Map<String, Object>> captured = tracker.getExceptions();
        assertEquals("com.acme.billing.BillingService", captured.get(0).get("className"));
        assertEquals("chargeCustomer", captured.get(0).get("methodName"));
        assertEquals(88, captured.get(0).get("lineNumber"));
    }

    @Test
    void fallsBackToDeepestCauseFirstFrameWhenOnlyInfrastructureFramesExist() {
        RuntimeException rootCause = new RuntimeException("jdk only failure");
        rootCause.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "java.util.Objects",
                        "requireNonNull", "Objects.java", 209)
        });
        RuntimeException wrapper = new RuntimeException("wrapper failure", rootCause);
        wrapper.setStackTrace(new StackTraceElement[] {
                new StackTraceElement(
                        "org.springframework.web.filter.OncePerRequestFilter",
                        "doFilter", "OncePerRequestFilter.java", 116)
        });
        PulseOpsExceptionTracker tracker = new PulseOpsExceptionTracker();

        tracker.capture(wrapper);

        List<java.util.Map<String, Object>> captured = tracker.getExceptions();
        assertEquals("java.util.Objects", captured.get(0).get("className"));
        assertEquals(209, captured.get(0).get("lineNumber"));
    }
}
