package com.pulseops.brainservice.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "pulseops.security.oidc.enabled", havingValue = "true")
public class OidcClientRegistrationConfiguration {

    @Bean
    ClientRegistrationRepository clientRegistrationRepository(
            @Value("${pulseops.security.oidc.issuer-uri}") String issuerUri,
            @Value("${pulseops.security.oidc.client-id}") String clientId,
            @Value("${pulseops.security.oidc.client-secret}") String clientSecret) {
        if (issuerUri.isBlank() || clientId.isBlank() || clientSecret.isBlank()) {
            throw new IllegalStateException(
                    "OIDC requires PULSEOPS_OIDC_ISSUER_URI, PULSEOPS_OIDC_CLIENT_ID, "
                            + "and PULSEOPS_OIDC_CLIENT_SECRET");
        }
        ClientRegistration registration = ClientRegistrations
                .fromIssuerLocation(issuerUri)
                .registrationId("pulseops")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid", "profile", "email")
                .userNameAttributeName("sub")
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }
}
