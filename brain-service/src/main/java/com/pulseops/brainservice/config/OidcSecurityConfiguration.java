package com.pulseops.brainservice.config;

import com.pulseops.brainservice.controller.OperatorSessionController;
import com.pulseops.brainservice.security.OperatorApiKeyAuthenticationFilter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class OidcSecurityConfiguration {

    private static final Logger log = LoggerFactory.getLogger(OidcSecurityConfiguration.class);

    @Bean
    @Order(1)
    @ConditionalOnProperty(name = "pulseops.security.oidc.enabled", havingValue = "true")
    SecurityFilterChain oidcSecurityFilterChain(
            HttpSecurity http,
            OperatorApiKeyAuthenticationFilter serviceKeyFilter,
            ClientRegistrationRepository clientRegistrationRepository,
            @Value("${pulseops.security.oidc.role-claim:roles}") String roleClaim,
            @Value("${pulseops.security.oidc.admin-groups:ADMIN}") String adminGroups,
            @Value("${pulseops.security.oidc.operator-groups:OPERATOR}") String operatorGroups,
            @Value("${pulseops.security.oidc.viewer-groups:VIEWER}") String viewerGroups)
            throws Exception {
        Set<String> admin = csv(adminGroups);
        Set<String> operator = csv(operatorGroups);
        Set<String> viewer = csv(viewerGroups);
        var authorizationRequestResolver = new DefaultOAuth2AuthorizationRequestResolver(
                clientRegistrationRepository, "/oauth2/authorization");
        authorizationRequestResolver.setAuthorizationRequestCustomizer(
                builder -> builder.additionalParameters(
                        parameters -> parameters.put("prompt", "login")));
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .ignoringRequestMatchers(
                                OidcSecurityConfiguration::isAnonymousRequest,
                                OidcSecurityConfiguration::isServiceAccountRequest,
                                new AntPathRequestMatcher("/api/v1/auth/session", "POST"),
                                new AntPathRequestMatcher("/api/v1/registry/**"),
                                new AntPathRequestMatcher("/api/v1/observability/snapshots"),
                                new AntPathRequestMatcher("/api/v1/observability/alerts")))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/", "/index.html", "/assets/**", "/favicon.ico",
                                "/api/v1/auth/session", "/api/v1/auth/session/demo",
                                "/actuator/health",
                                "/oauth2/**", "/login/**",
                                "/api/v1/registry/register",
                                "/api/v1/registry/deregister").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/observability/snapshots",
                                "/api/v1/observability/alerts")
                                .permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/ai/configuration")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/incidents/resolved")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/configuration")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/configuration/verify")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/incident-lifecycle/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/chaos/**",
                                "/api/v1/incidents/**", "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers("/api/v1/action-history/**",
                                "/api/v1/observability/history/**")
                                .hasAnyRole("VIEWER", "OPERATOR", "ADMIN")
                        .requestMatchers("/api/v1/**")
                                .hasAnyRole("VIEWER", "OPERATOR", "ADMIN")
                        .anyRequest().permitAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        (request, response, exception) ->
                                response.sendError(401, "Authentication required")))
                .oauth2Login(oauth -> oauth
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(authorizationRequestResolver))
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(
                                mappedOidcUserService(roleClaim, admin, operator, viewer)))
                        .successHandler((request, response, authentication) -> {
                            OidcUser user = (OidcUser) authentication.getPrincipal();
                            var session = request.getSession(true);
                            session.setAttribute(OperatorSessionController.AUTHENTICATED_ATTRIBUTE,
                                    Boolean.TRUE);
                            session.setAttribute(OperatorSessionController.USER_ATTRIBUTE,
                                    displayName(user));
                            session.setAttribute(OperatorSessionController.ROLES_ATTRIBUTE,
                                    authentication.getAuthorities().stream()
                                            .map(GrantedAuthority::getAuthority)
                                            .filter(authority -> Set.of(
                                                    "ROLE_VIEWER", "ROLE_OPERATOR", "ROLE_ADMIN")
                                                    .contains(authority))
                                            .map(authority -> authority.substring(5))
                                            .toList());
                            response.sendRedirect("/");
                        })
                        .failureHandler((request, response, exception) -> {
                            log.warn("OIDC sign-in failed ({}); check identity-provider "
                                            + "credentials and client configuration",
                                    exception.getClass().getSimpleName());
                            response.sendRedirect("/?authError=login_failed");
                        }))
                .addFilterBefore(serviceKeyFilter, CsrfFilter.class);
        return http.build();
    }

    @Bean
    @Order(1)
    @ConditionalOnProperty(
            name = "pulseops.security.oidc.enabled", havingValue = "false", matchIfMissing = true)
    SecurityFilterChain securityWithoutOidc(
            HttpSecurity http, OperatorApiKeyAuthenticationFilter serviceKeyFilter)
            throws Exception {
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .ignoringRequestMatchers(
                                OidcSecurityConfiguration::isAnonymousRequest,
                                OidcSecurityConfiguration::isServiceAccountRequest,
                                new AntPathRequestMatcher("/api/v1/auth/session", "POST"),
                                new AntPathRequestMatcher("/api/v1/registry/**"),
                                new AntPathRequestMatcher("/api/v1/observability/snapshots"),
                                new AntPathRequestMatcher("/api/v1/observability/alerts")))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/v1/auth/session", "/api/v1/auth/session/demo",
                                "/actuator/health",
                                "/oauth2/**", "/login/**", "/", "/index.html",
                                "/assets/**", "/favicon.ico", "/api/v1/registry/register",
                                "/api/v1/registry/deregister")
                                .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/observability/snapshots",
                                "/api/v1/observability/alerts")
                                .permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/incidents/resolved")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/ai/configuration")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/configuration")
                                .hasRole("ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ai/configuration/verify")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/incident-lifecycle/**",
                                "/api/v1/chaos/**", "/api/v1/incidents/**",
                                "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/registry/**")
                                .hasAnyRole("OPERATOR", "ADMIN")
                        .requestMatchers("/api/v1/action-history/**",
                                "/api/v1/observability/history/**",
                                "/api/v1/control-plane/**",
                                "/api/v1/observability/snapshots/**",
                                "/api/v1/ai/**", "/api/v1/incident-lifecycle/**",
                                "/api/v1/incidents/**", "/api/v1/chaos/**",
                                "/api/v1/operations/**", "/api/v1/diagnosis/**",
                                "/api/v1/system/**", "/api/v1/registry/services/**")
                                .authenticated()
                        .anyRequest().permitAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        (request, response, exception) ->
                                response.sendError(401, "Authentication required")))
                .addFilterBefore(serviceKeyFilter, CsrfFilter.class);
        return http.build();
    }

    private OidcUserService mappedOidcUserService(
            String roleClaim,
            Set<String> adminGroups,
            Set<String> operatorGroups,
            Set<String> viewerGroups) {
        return new OidcUserService() {
            @Override
            public OidcUser loadUser(OidcUserRequest request) {
                OidcUser user = super.loadUser(request);
                Set<String> groups = claimValues(user.getClaims().get(roleClaim));
                Set<String> roles = new LinkedHashSet<>();
                if (matches(groups, adminGroups)) {
                    roles.add("ROLE_ADMIN");
                } else if (matches(groups, operatorGroups)) {
                    roles.add("ROLE_OPERATOR");
                } else if (matches(groups, viewerGroups)) {
                    roles.add("ROLE_VIEWER");
                } else {
                    roles.add("ROLE_VIEWER");
                }
                Collection<GrantedAuthority> authorities = new ArrayList<>(user.getAuthorities());
                roles.forEach(role -> authorities.add(new SimpleGrantedAuthority(role)));
                return new DefaultOidcUser(authorities, user.getIdToken(), user.getUserInfo(), "sub");
            }
        };
    }

    private String displayName(OidcUser user) {
        String name = user.getClaimAsString("preferred_username");
        if (name == null || name.isBlank()) {
            name = user.getClaimAsString("email");
        }
        return name == null || name.isBlank() ? user.getSubject() : name;
    }

    private Set<String> claimValues(Object value) {
        if (value instanceof Collection<?> values) {
            return values.stream().map(String::valueOf).map(this::normalize).collect(
                    java.util.stream.Collectors.toSet());
        }
        if (value instanceof String string && !string.isBlank()) {
            return Set.of(normalize(string));
        }
        return Set.of();
    }

    private boolean matches(Set<String> groups, Set<String> configuredGroups) {
        return groups.stream().anyMatch(configuredGroups::contains);
    }

    private Set<String> csv(String values) {
        if (values == null || values.isBlank()) {
            return Set.of();
        }
        return java.util.Arrays.stream(values.split(","))
                .map(this::normalize)
                .filter(value -> !value.isBlank())
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private String normalize(String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return normalized.startsWith("ROLE_") ? normalized.substring(5) : normalized;
    }

    private static boolean isServiceAccountRequest(
            jakarta.servlet.http.HttpServletRequest request) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        return authentication != null
                && "pulseops-service-account".equals(authentication.getPrincipal());
    }

    private static boolean isAnonymousRequest(
            jakarta.servlet.http.HttpServletRequest request) {
        var authentication = org.springframework.security.core.context.SecurityContextHolder
                .getContext().getAuthentication();
        return authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal());
    }
}
