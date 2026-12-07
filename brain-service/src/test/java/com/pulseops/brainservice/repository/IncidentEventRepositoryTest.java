package com.pulseops.brainservice.repository;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.IncidentEventEntity;
import com.pulseops.brainservice.config.AiProperties;
import com.pulseops.brainservice.config.McpProperties;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:incident-cleanup;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@EnableConfigurationProperties({AiProperties.class, McpProperties.class})
class IncidentEventRepositoryTest {

    @Autowired
    private IncidentEventRepository eventRepository;

    @Autowired
    private IncidentRepository incidentRepository;

    @Test
    void deletesOnlyEventsOwnedByResolvedIncidentsBeforeParentDeletion() {
        IncidentEntity resolved = incidentRepository.saveAndFlush(new IncidentEntity(
                "INC-RESOLVED", "payments", "HIGH", "RESOLVED", Instant.now()));
        IncidentEntity open = incidentRepository.saveAndFlush(new IncidentEntity(
                "INC-OPEN", "orders", "HIGH", "OPEN", Instant.now()));
        eventRepository.saveAllAndFlush(List.of(
                new IncidentEventEntity(resolved, "RESOLVED", "SYSTEM", "Closed", Instant.now()),
                new IncidentEventEntity(open, "DETECTED", "SYSTEM", "Opened", Instant.now())));

        assertEquals(1, eventRepository.deleteEventsForResolvedIncidents());
        incidentRepository.deleteAll(incidentRepository.findByStatusIgnoreCase("RESOLVED"));
        incidentRepository.flush();

        assertEquals(1, incidentRepository.count());
        assertEquals(1, eventRepository.count());
        assertEquals("INC-OPEN", eventRepository.findAll().get(0).getIncident().getIncidentId());
    }
}
