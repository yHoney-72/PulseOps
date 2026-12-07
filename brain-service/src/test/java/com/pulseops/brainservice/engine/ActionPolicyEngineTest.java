package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.RemediationDecision;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ActionPolicyEngineTest {

    @Test
    void downServiceRequiresApprovalForRestart() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setStatus("DOWN");
        service.setAutoHealEnabled(true);
        service.setApprovalRequired(true);
        when(repository.findById("payment-service")).thenReturn(Optional.of(service));

        ActionPolicyEngine engine = new ActionPolicyEngine(repository);
        ReflectionTestUtils.setField(engine, "allowedServices", "payment-service");

        RemediationDecision decision = engine.evaluate("payment-service", new DiagnosisResponse());

        assertEquals(RemediationDecision.ActionType.RESTART_SERVICE, decision.actionType());
        assertFalse(decision.approved());
    }

    @Test
    void wildcardDoesNotGrantRemediationPermission() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setStatus("DOWN");
        service.setAutoHealEnabled(true);
        when(repository.findById("payment-service")).thenReturn(Optional.of(service));

        ActionPolicyEngine engine = new ActionPolicyEngine(repository);
        ReflectionTestUtils.setField(engine, "allowedServices", "*");

        RemediationDecision decision = engine.evaluate("payment-service", new DiagnosisResponse());

        assertEquals(RemediationDecision.ActionType.NO_ACTION, decision.actionType());
        assertFalse(decision.approved());
    }

    @Test
    void codeFixDiagnosisProposesCodeFixActionRequiringApprovalWhenAllowlisted() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("order-service");
        service.setStatus("UP");
        service.setAutoHealEnabled(true);
        service.setApprovalRequired(true);
        when(repository.findById("order-service")).thenReturn(Optional.of(service));

        DiagnosisResponse diagnosis = new DiagnosisResponse();
        diagnosis.setHasCodeFix(true);
        diagnosis.setRootCause("Uncaught NullPointerException in OrderController");
        diagnosis.setTargetFilePath("order-service/src/main/java/com/pulseops/orderservice/controller/OrderController.java");
        diagnosis.setOriginalSnippet("return x.toString();");
        diagnosis.setPatchedSnippet("return x == null ? \"\" : x.toString();");

        ActionPolicyEngine engine = new ActionPolicyEngine(repository);
        ReflectionTestUtils.setField(engine, "allowedServices", "order-service");

        RemediationDecision decision = engine.evaluate("order-service", diagnosis);

        assertEquals(RemediationDecision.ActionType.CODE_FIX, decision.actionType());
        assertFalse(decision.approved());
    }
}
