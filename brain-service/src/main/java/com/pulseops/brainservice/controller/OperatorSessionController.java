package com.pulseops.brainservice.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.web.csrf.CsrfToken;

@RestController
@RequestMapping("/api/v1/auth/session")
public class OperatorSessionController {

    public static final String AUTHENTICATED_ATTRIBUTE =
            OperatorSessionController.class.getName() + ".authenticated";
    public static final String USER_ATTRIBUTE =
            OperatorSessionController.class.getName() + ".user";
    public static final String ROLES_ATTRIBUTE =
            OperatorSessionController.class.getName() + ".roles";

    private final boolean oidcEnabled;

    public OperatorSessionController(
            @Value("${pulseops.security.oidc.enabled:false}") boolean oidcEnabled) {
        this.oidcEnabled = oidcEnabled;
    }

    @GetMapping
    public ResponseEntity<SessionStatus> status(HttpServletRequest request, CsrfToken csrfToken) {
        HttpSession session = request.getSession(false);
        if (isAuthenticated(session)) {
            return ResponseEntity.ok(new SessionStatus(
                    true,
                    oidcEnabled,
                    (String) session.getAttribute(USER_ATTRIBUTE),
                    roles(session),
                    csrfToken.getToken()));
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new SessionStatus(
                        false, oidcEnabled, null, java.util.List.of(), csrfToken.getToken()));
    }

    @PostMapping
    public ResponseEntity<SessionStatus> login() {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(new SessionStatus(false, oidcEnabled, null, java.util.List.of(), null));
    }

    @DeleteMapping
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return ResponseEntity.noContent().build();
    }

    private java.util.List<String> roles(HttpSession session) {
        Object value = session.getAttribute(ROLES_ATTRIBUTE);
        if (value instanceof java.util.List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return java.util.List.of();
    }

    private boolean isAuthenticated(HttpSession session) {
        return session != null && Boolean.TRUE.equals(session.getAttribute(AUTHENTICATED_ATTRIBUTE));
    }

    public record SessionStatus(
            boolean authenticated,
            boolean oidcEnabled,
            String user,
            java.util.List<String> roles,
            String csrfToken) {}
}
