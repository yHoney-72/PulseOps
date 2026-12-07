package com.pulseops.starter.web;

import com.pulseops.starter.chaos.PulseOpsChaosService;
import com.pulseops.starter.config.PulseOpsProperties;
import com.pulseops.starter.config.RuntimeEnvironment;
import com.pulseops.starter.diagnostics.PulseOpsExceptionTracker;
import com.pulseops.starter.healing.PulseOpsLiveHealingService;
import com.pulseops.starter.logging.PulseOpsLogBufferAppender;
import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.core.env.Environment;

@RestController
@RequestMapping("/pulseops")
public class PulseOpsActuatorEndpoints {

    private final PulseOpsLogBufferAppender logAppender;
    private final PulseOpsChaosService chaosService;
    private final PulseOpsLiveHealingService healingService;
    private final PulseOpsExceptionTracker exceptionTracker;
    private final PulseOpsProperties properties;
    private final Environment environment;

    public PulseOpsActuatorEndpoints(PulseOpsLogBufferAppender logAppender,
                                     PulseOpsChaosService chaosService,
                                     PulseOpsLiveHealingService healingService,
                                     PulseOpsExceptionTracker exceptionTracker,
                                     PulseOpsProperties properties,
                                     Environment environment) {
        this.logAppender = logAppender;
        this.chaosService = chaosService;
        this.healingService = healingService;
        this.exceptionTracker = exceptionTracker;
        this.properties = properties;
        this.environment = environment;
    }

    public PulseOpsActuatorEndpoints(PulseOpsLogBufferAppender logAppender,
                                     PulseOpsChaosService chaosService,
                                     PulseOpsLiveHealingService healingService,
                                     PulseOpsExceptionTracker exceptionTracker,
                                     PulseOpsProperties properties) {
        this(logAppender, chaosService, healingService, exceptionTracker, properties, null);
    }

    @GetMapping(value = "/logs", produces = "text/plain")
    public String logs(@RequestParam(name = "lines", defaultValue = "100") int lines) {
        return String.join(System.lineSeparator(), logAppender.getLatestLines(lines));
    }

    @GetMapping("/runtime")
    public Map<String, Object> runtime() {
        Runtime runtime = Runtime.getRuntime();
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("pid", ProcessHandle.current().pid());
        metadata.put("serviceName", environment == null
                ? "unknown-service"
                : environment.getProperty("spring.application.name", "unknown-service"));
        metadata.put("heapUsedMb", (runtime.totalMemory() - runtime.freeMemory()) / 1024 / 1024);
        metadata.put("heapMaxMb", runtime.maxMemory() / 1024 / 1024);
        metadata.put("activeThreads", ManagementFactory.getThreadMXBean().getThreadCount());
        metadata.put("runtimeType", properties.getRuntimeType().isBlank()
                ? RuntimeEnvironment.detectRuntimeType()
                : properties.getRuntimeType().trim().toUpperCase(java.util.Locale.ROOT));
        return metadata;
    }

    @PostMapping("/chaos")
    public Map<String, Object> chaos(@RequestBody Map<String, Object> request) {
        String type = String.valueOf(request.getOrDefault("type", "")).toUpperCase();
        switch (type) {
            case "LATENCY" -> chaosService.injectLatency(integerValue(request, 1, 30_000, "LATENCY"));
            case "ERROR" -> chaosService.injectErrorRate(decimalValue(request, 0.0, 1.0, "ERROR"));
            case "MEMORY" -> chaosService.injectMemorySpike(integerValue(request, 1, 256, "MEMORY"));
            case "RESET" -> chaosService.resetAll();
            default -> throw new IllegalArgumentException("Unknown chaos type: " + type);
        }
        return chaosService.getActiveConfiguration();
    }

    private static int integerValue(Map<String, Object> request, int minimum, int maximum,
                                    String type) {
        Object rawValue = request.get("value");
        try {
            if (!(rawValue instanceof Number number)) {
                throw new NumberFormatException();
            }
            int value = new BigDecimal(number.toString()).intValueExact();
            if (value >= minimum && value <= maximum) {
                return value;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Report malformed and out-of-range values consistently as a bad request.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                type + " value must be an integer between " + minimum + " and " + maximum);
    }

    private static double decimalValue(Map<String, Object> request, double minimum, double maximum,
                                       String type) {
        Object rawValue = request.get("value");
        try {
            if (!(rawValue instanceof Number number)) {
                throw new NumberFormatException();
            }
            double value = new BigDecimal(number.toString()).doubleValue();
            if (Double.isFinite(value) && value >= minimum && value <= maximum) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Report malformed and out-of-range values consistently as a bad request.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                type + " value must be between " + minimum + " and " + maximum);
    }

    @GetMapping("/chaos")
    public Map<String, Object> chaosStatus() {
        return chaosService.getActiveConfiguration();
    }

    @PostMapping("/heal")
    public Map<String, Object> heal(@RequestBody Map<String, Object> request) {
        String action = String.valueOf(request.getOrDefault("action", "")).toUpperCase();
        Map<String, Object> result = new LinkedHashMap<>();
        switch (action) {
            case "FLUSH_CACHE" -> result.putAll(healingService.flushCachesAndGc());
            case "THROTTLE" -> {
                int value = throttleValue(request);
                healingService.applyTrafficThrottle(value);
                result.put("maxConcurrentRequests", value);
            }
            case "RESET" -> {
                healingService.resetHealingControls();
                result.put("maxConcurrentRequests",
                        PulseOpsLiveHealingService.DEFAULT_MAX_CONCURRENT_REQUESTS);
            }
            default -> throw new IllegalArgumentException("Unknown healing action: " + action);
        }
        result.put("action", action);
        return result;
    }

    private static int throttleValue(Map<String, Object> request) {
        if (!request.containsKey("value")) {
            return 10;
        }

        Object rawValue = request.get("value");
        try {
            if (!(rawValue instanceof Number number)) {
                throw new NumberFormatException();
            }
            int value = new BigDecimal(number.toString()).intValueExact();
            if (value >= 1) {
                return value;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // Report malformed and out-of-range values consistently as a bad request.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "THROTTLE value must be an integer greater than or equal to 1");
    }

    @GetMapping("/exceptions")
    public List<Map<String, Object>> exceptions() {
        return exceptionTracker.getExceptions();
    }

}
