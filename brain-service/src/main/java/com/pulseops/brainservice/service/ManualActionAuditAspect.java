package com.pulseops.brainservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.controller.OperatorSessionController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Aspect
@Component
public class ManualActionAuditAspect {

    private final ManualActionHistoryService historyService;
    private final ObjectMapper objectMapper;

    public ManualActionAuditAspect(
            ManualActionHistoryService historyService, ObjectMapper objectMapper) {
        this.historyService = historyService;
        this.objectMapper = objectMapper;
    }

    @Around("within(com.pulseops.brainservice.controller..*)")
    public Object auditMutation(ProceedingJoinPoint joinPoint) throws Throwable {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null || !isAudited(attributes.getRequest())) {
            return joinPoint.proceed();
        }

        HttpServletRequest request = attributes.getRequest();
        HttpServletResponse response = attributes.getResponse();
        Map<String, Object> input = requestPayload(joinPoint.getArgs());
        Object result;
        try {
            result = joinPoint.proceed();
        } catch (Throwable failure) {
            record(request, response, input, 500, Map.of(
                    "error", "ACTION_FAILED",
                    "failureType", failure.getClass().getSimpleName()));
            throw failure;
        }

        int status = result instanceof ResponseEntity<?> responseEntity
                ? responseEntity.getStatusCode().value()
                : response == null ? 200 : response.getStatus();
        record(request, response, input, status, responsePayload(result));
        return result;
    }

    private boolean isAudited(HttpServletRequest request) {
        String method = request.getMethod();
        if (!("POST".equals(method) || "PUT".equals(method)
                || "PATCH".equals(method) || "DELETE".equals(method))) {
            return false;
        }
        String path = request.getServletPath();
        return path.startsWith("/api/v1/")
                && !path.startsWith("/api/v1/auth/session")
                && !path.startsWith("/api/v1/registry/register")
                && !path.startsWith("/api/v1/registry/deregister")
                && !path.startsWith("/api/v1/observability/snapshots");
    }

    private Map<String, Object> requestPayload(Object[] arguments) {
        for (Object argument : arguments) {
            if (argument instanceof Map<?, ?> map) {
                return stringKeyMap(map);
            }
            if (argument != null && argument.getClass().isRecord()) {
                try {
                    return objectMapper.convertValue(argument, Map.class);
                } catch (IllegalArgumentException ignored) {
                    return Map.of();
                }
            }
        }
        return Map.of();
    }

    private Map<String, Object> responsePayload(Object result) {
        Object body = result instanceof ResponseEntity<?> responseEntity
                ? responseEntity.getBody() : result;
        if (body == null) {
            return Map.of();
        }
        if (body instanceof Map<?, ?> map) {
            return stringKeyMap(map);
        }
        try {
            return objectMapper.convertValue(body, Map.class);
        } catch (IllegalArgumentException exception) {
            return Map.of("result", body.getClass().getSimpleName());
        }
    }

    private Map<String, Object> stringKeyMap(Map<?, ?> map) {
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((key, value) -> result.put(String.valueOf(key), value));
        return result;
    }

    private void record(
            HttpServletRequest request,
            HttpServletResponse response,
            Map<String, Object> input,
            int status,
            Map<String, Object> output) {
        String actor = "UNKNOWN";
        var session = request.getSession(false);
        if (session != null) {
            Object user = session.getAttribute(OperatorSessionController.USER_ATTRIBUTE);
            if (user instanceof String name && !name.isBlank()) {
                actor = name;
            }
        }
        if ("UNKNOWN".equals(actor)) {
            Authentication authentication =
                    SecurityContextHolder.getContext().getAuthentication();
            if (authentication != null && authentication.isAuthenticated()) {
                actor = authentication.getName();
            }
        }

        String method = request.getMethod();
        String path = request.getServletPath();
        String action = actionName(method, path, input);
        String target = target(path);
        historyService.record(target, actor, action, status, input, output);
    }

    private String actionName(String method, String path, Map<String, Object> input) {
        Object requestedAction = input.getOrDefault("action", input.get("type"));
        if (requestedAction != null) {
            return String.valueOf(requestedAction).toUpperCase(java.util.Locale.ROOT);
        }
        String[] parts = path.split("/");
        return method + " " + (parts.length > 1 ? parts[parts.length - 1] : "operation");
    }

    private String target(String path) {
        String[] parts = path.split("/");
        if (parts.length > 4 && "chaos".equals(parts[3])) {
            return parts[4];
        }
        if (parts.length > 5 && "services".equals(parts[4])) {
            return parts[5];
        }
        if (parts.length > 5 && "incident-lifecycle".equals(parts[3])) {
            return parts[5];
        }
        if (parts.length > 4) {
            return parts[4];
        }
        return "Brain Service";
    }
}
