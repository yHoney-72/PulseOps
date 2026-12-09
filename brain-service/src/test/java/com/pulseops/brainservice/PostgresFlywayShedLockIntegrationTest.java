package com.pulseops.brainservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "pulseops.ai.enabled=false",
                "pulseops.polling.enabled=false",
                "pulseops.ui.open-browser=false"
        })
class PostgresFlywayShedLockIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void postgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform",
                () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.sql.init.mode", () -> "never");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IncidentRepository incidentRepository;

    @Autowired
    private LockProvider lockProvider;

    @Test
    void flywayMigratesSchemaHibernateValidatesEntitiesAndShedLockCoordinatesReplicas() {
        Integer appliedMigrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = true",
                Integer.class);
        assertThat(appliedMigrations).isEqualTo(1);

        Instant now = Instant.now();
        IncidentEntity recent = new IncidentEntity(
                "INC-PG-1", "checkout-service", "HIGH", "OPEN", now.minusSeconds(30));
        IncidentEntity stale = new IncidentEntity(
                "INC-PG-2", "checkout-service", "LOW", "RESOLVED", now.minusSeconds(30));
        incidentRepository.saveAll(List.of(recent, stale));

        List<IncidentEntity> activeWindow = incidentRepository.findByTriggeredAtAfterAndStatusIn(
                now.minusSeconds(120), List.of("OPEN", "INVESTIGATING"));
        assertThat(activeWindow)
                .extracting(IncidentEntity::getIncidentId)
                .containsExactly("INC-PG-1");

        LockConfiguration lockConfig = new LockConfiguration(
                Instant.now(),
                "ServiceHealthPoller_pollMonitoredServices",
                Duration.ofSeconds(30),
                Duration.ofSeconds(2));
        Optional<SimpleLock> primaryLock = lockProvider.lock(lockConfig);
        assertThat(primaryLock).isPresent();
        try {
            Optional<SimpleLock> secondReplicaAttempt = lockProvider.lock(lockConfig);
            assertThat(secondReplicaAttempt).isEmpty();
        } finally {
            primaryLock.get().unlock();
        }
    }
}
