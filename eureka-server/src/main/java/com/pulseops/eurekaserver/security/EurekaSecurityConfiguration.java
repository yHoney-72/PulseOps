package com.pulseops.eurekaserver.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableConfigurationProperties(EurekaSecurityProperties.class)
public class EurekaSecurityConfiguration {

    private static final int MINIMUM_PASSWORD_LENGTH = 32;

    @Bean
    SecurityFilterChain eurekaSecurityFilterChain(
            HttpSecurity http, EurekaSecurityProperties properties) throws Exception {
        http.csrf(csrf -> csrf.disable());
        if (properties.isEnabled()) {
            http.authorizeHttpRequests(authorize -> authorize
                            .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                            .anyRequest().authenticated())
                    .httpBasic(Customizer.withDefaults())
                    .sessionManagement(session -> session
                            .sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        } else {
            http.authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
        }
        return http.build();
    }

    @Bean
    PasswordEncoder eurekaPasswordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService eurekaUserDetailsService(
            EurekaSecurityProperties properties, PasswordEncoder eurekaPasswordEncoder) {
        if (!properties.isEnabled()) {
            return username -> {
                throw new UsernameNotFoundException(
                        "Eureka HTTP Basic authentication is disabled");
            };
        }
        validateCredentials(properties);
        return new InMemoryUserDetailsManager(User.withUsername(properties.getUsername())
                .password(eurekaPasswordEncoder.encode(properties.getPassword()))
                .roles("EUREKA")
                .build());
    }

    @Bean
    ApplicationRunner validateEurekaSecurityConfiguration(
            EurekaSecurityProperties properties,
            @Value("${server.address:127.0.0.1}") String serverAddress) {
        if (properties.isEnabled()) {
            validateCredentials(properties);
        } else if (!isLoopback(serverAddress)) {
            throw new IllegalStateException(
                    "Eureka must use loopback binding unless HTTP Basic security is enabled");
        }
        return arguments -> {};
    }

    private static void validateCredentials(EurekaSecurityProperties properties) {
        if (properties.getUsername() == null || properties.getUsername().isBlank()
                || properties.getPassword() == null
                || properties.getPassword().length() < MINIMUM_PASSWORD_LENGTH) {
            throw new IllegalStateException(
                    "Eureka security requires a username and password of at least 32 characters");
        }
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException exception) {
            throw new IllegalStateException("Invalid Eureka server.address: " + address, exception);
        }
    }
}
