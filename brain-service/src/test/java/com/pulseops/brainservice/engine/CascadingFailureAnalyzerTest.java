package com.pulseops.brainservice.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pulseops.brainservice.entity.IncidentEntity;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CascadingFailureAnalyzerTest {

    @Test
    void doesNotSeedHardcodedEdgesAndKeepsDependencyGraphStrictlyDirected() {
        IncidentRepository incidentRepo = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepo = mock(RegisteredServiceRepository.class);

        CascadingFailureAnalyzer analyzer =
                new CascadingFailureAnalyzer(incidentRepo, serviceRepo);

        assertTrue(analyzer.getDownstreamDependencies("api-gateway").isEmpty());
        assertTrue(analyzer.getDownstreamDependencies("order-service").isEmpty());

        analyzer.addDependency("edge-proxy", "checkout-service");

        assertEquals(Set.of("checkout-service"), analyzer.getDownstreamDependencies("edge-proxy"));
        assertTrue(analyzer.getDownstreamDependencies("checkout-service").isEmpty(),
                "addDependency must not insert reverse edges");
    }

    @Test
    void usesConfiguredAndDiscoveredTopologyWithTimeWindowedQuery() {
        IncidentRepository incidentRepo = mock(IncidentRepository.class);
        RegisteredServiceRepository serviceRepo = mock(RegisteredServiceRepository.class);

        RegisteredServiceEntity billing = new RegisteredServiceEntity();
        billing.setServiceName("billing-service");
        RegisteredServiceEntity ledger = new RegisteredServiceEntity();
        ledger.setServiceName("ledger-service");
        when(serviceRepo.findAll()).thenReturn(List.of(billing, ledger));

        CascadingFailureAnalyzer analyzer = new CascadingFailureAnalyzer(
                incidentRepo, serviceRepo, "edge-proxy->checkout-service");

        analyzer.inferDependencies(
                "checkout-service",
                "java.net.ConnectException: Connection refused to billing-service:8083");

        assertEquals(Set.of("billing-service"), analyzer.getDownstreamDependencies("checkout-service"));
        assertTrue(analyzer.getDownstreamDependencies("billing-service").isEmpty());

        IncidentEntity existingBillingIncident = new IncidentEntity(
                "INC-BILLING", "billing-service", "HIGH", "OPEN", Instant.now().minusSeconds(15));
        IncidentEntity newCheckoutIncident = new IncidentEntity(
                "INC-CHECKOUT", "checkout-service", "HIGH", "OPEN", Instant.now());

        when(incidentRepo.findByTriggeredAtAfterAndStatusIn(any(Instant.class), anyCollection()))
                .thenReturn(List.of(existingBillingIncident));
        when(incidentRepo.findByIncidentId("INC-CHECKOUT"))
                .thenReturn(Optional.of(newCheckoutIncident));

        analyzer.analyzeNewIncident("checkout-service", "INC-CHECKOUT");

        verify(incidentRepo, never()).findAll();
        verify(incidentRepo).findByTriggeredAtAfterAndStatusIn(any(Instant.class), anyCollection());
        assertEquals("billing-service", newCheckoutIncident.getRootCauseService());
        assertTrue(newCheckoutIncident.isSuppressedAsCascade());
        assertEquals("billing-service", existingBillingIncident.getRootCauseService());
        assertFalse(existingBillingIncident.isSuppressedAsCascade());
    }
}
