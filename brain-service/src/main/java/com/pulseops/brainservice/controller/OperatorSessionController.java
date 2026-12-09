package com.pulseops.brainservice.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
    private final boolean demoEnabled;
    private final SecurityContextRepository securityContextRepository =
            new HttpSessionSecurityContextRepository();

    public OperatorSessionController(
            @Value("${pulseops.security.oidc.enabled:false}") boolean oidcEnabled,
            @Value("${pulseops.demo.enabled:false}") boolean demoEnabled) {
        this.oidcEnabled = oidcEnabled;
        this.demoEnabled = demoEnabled;
    }

    @GetMapping
    public ResponseEntity<SessionStatus> status(HttpServletRequest request, CsrfToken csrfToken) {
        HttpSession session = request.getSession(false);
        if (isAuthenticated(session)) {
            return ResponseEntity.ok(new SessionStatus(
                    true,
                    oidcEnabled,
                    demoEnabled,
                    (String) session.getAttribute(USER_ATTRIBUTE),
                    roles(session),
                    csrfToken.getToken()));
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new SessionStatus(
                        false, oidcEnabled, demoEnabled, null, List.of(), csrfToken.getToken()));
    }

    @PostMapping
    public ResponseEntity<SessionStatus> login() {
        return ResponseEntity.status(HttpStatus.GONE)
                .body(new SessionStatus(false, oidcEnabled, demoEnabled, null, List.of(), null));
    }

    @PostMapping("/demo")
    public ResponseEntity<SessionStatus> demoLogin(
            HttpServletRequest request,
            HttpServletResponse response) {
        if (!demoEnabled) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new SessionStatus(
                            false, oidcEnabled, false, null, List.of(), null));
        }
        HttpSession session = request.getSession(true);
        List<String> demoRoles = List.of("OPERATOR");
        session.setAttribute(AUTHENTICATED_ATTRIBUTE, Boolean.TRUE);
        session.setAttribute(USER_ATTRIBUTE, "portfolio-demo");
        session.setAttribute(ROLES_ATTRIBUTE, demoRoles);

        var authentication = new UsernamePasswordAuthenticationToken(
                "portfolio-demo",
                "N/A",
                List.of(new SimpleGrantedAuthority("ROLE_OPERATOR")));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        String csrfValue = csrfToken != null ? csrfToken.getToken() : null;
        return ResponseEntity.ok(new SessionStatus(
                true, oidcEnabled, true, "portfolio-demo", demoRoles, csrfValue));
    }

    @DeleteMapping
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return ResponseEntity.noContent().build();
    }

    private List<String> roles(HttpSession session) {
        Object value = session.getAttribute(ROLES_ATTRIBUTE);
        if (value instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    private boolean isAuthenticated(HttpSession session) {
        return session != null && Boolean.TRUE.equals(session.getAttribute(AUTHENTICATED_ATTRIBUTE));
    }

    public record SessionStatus(
            boolean authenticated,
            boolean oidcEnabled,
            boolean demoEnabled,
            String user,
            List<String> roles,
            String csrfToken) {}
}
