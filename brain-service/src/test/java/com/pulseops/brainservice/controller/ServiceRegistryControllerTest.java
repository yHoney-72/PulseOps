package com.pulseops.brainservice.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

class ServiceRegistryControllerTest {

    @Test
    void registrationPersistsRuntimeAndRestartMetadata() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instanceRepository =
                mock(RegisteredServiceInstanceRepository.class);
        when(repository.findById("payment-service")).thenReturn(Optional.empty());
        ServiceRegistryController controller =
                new ServiceRegistryController(repository, instanceRepository);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");
        ServiceRegistryController.RegistrationRequest request =
                new ServiceRegistryController.RegistrationRequest(
                        "payment-service",
                        "10.0.0.8",
                        8081,
                        1234,
                        "KUBERNETES",
                        "http://10.0.0.8:8081/actuator/health",
                        "http://10.0.0.8:8081/pulseops/logs",
                        "/srv/payment",
                        "java -jar payment.jar",
                        "payment-pod",
                        "payment-deployment",
                        "kubectl rollout restart deployment/payment-deployment",
                        null,
                        "KUBERNETES:payment-deployment");

        assertEquals(HttpStatus.OK, controller.register(request, "registry-key").getStatusCode());

        org.mockito.ArgumentCaptor<RegisteredServiceEntity> captured =
                org.mockito.ArgumentCaptor.forClass(RegisteredServiceEntity.class);
        verify(repository).save(captured.capture());
        RegisteredServiceEntity registered = captured.getValue();
        assertEquals("KUBERNETES", registered.getRuntimeType());
        assertEquals("payment-pod", registered.getHost());
        assertEquals("payment-deployment", registered.getContainerName());
        assertEquals("kubectl rollout restart deployment/payment-deployment",
                registered.getRestartCommand());
        assertEquals(null, registered.getRestartWebhookUrl());
        org.mockito.ArgumentCaptor<RegisteredServiceInstanceEntity> instanceCapture =
                org.mockito.ArgumentCaptor.forClass(RegisteredServiceInstanceEntity.class);
        verify(instanceRepository).save(instanceCapture.capture());
        assertEquals("KUBERNETES:payment-deployment",
                instanceCapture.getValue().getInstanceId());
    }

    @Test
    void oversizedRegistrationTextIsSafelyClampedAndAccepted() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instanceRepository =
                mock(RegisteredServiceInstanceRepository.class);
        when(repository.findById("payment-service")).thenReturn(Optional.empty());
        when(instanceRepository.findById(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(Optional.empty());
        ServiceRegistryController controller =
                new ServiceRegistryController(repository, instanceRepository);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");

        String oversizedText = "x".repeat(40_000);
        ServiceRegistryController.RegistrationRequest request =
                new ServiceRegistryController.RegistrationRequest(
                        "payment-service", "10.0.0.8", 8081, 1234, "LOCAL_JVM",
                        "http://10.0.0.8:8081/actuator/health",
                        "http://10.0.0.8:8081/pulseops/logs",
                        oversizedText, oversizedText, "payment-host", null,
                        oversizedText, null, null);

        assertEquals(HttpStatus.OK, controller.register(request, "registry-key").getStatusCode());

        org.mockito.ArgumentCaptor<RegisteredServiceEntity> serviceCapture =
                org.mockito.ArgumentCaptor.forClass(RegisteredServiceEntity.class);
        verify(repository).save(serviceCapture.capture());
        RegisteredServiceEntity service = serviceCapture.getValue();
        assertEquals(32_000, service.getWorkingDir().length());
        assertEquals(32_000, service.getLaunchCommand().length());
        assertEquals(32_000, service.getRestartCommand().length());

        org.mockito.ArgumentCaptor<RegisteredServiceInstanceEntity> instanceCapture =
                org.mockito.ArgumentCaptor.forClass(RegisteredServiceInstanceEntity.class);
        verify(instanceRepository).save(instanceCapture.capture());
        assertEquals(32_000, instanceCapture.getValue().getRestartCommand().length());
        assertEquals(32_000, instanceCapture.getValue().getWorkingDir().length());
        assertEquals(32_000, instanceCapture.getValue().getLaunchCommand().length());
    }

    @Test
    void registrationRejectsMissingApiKeyAndInvalidWebhookUrl() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        ServiceRegistryController controller = new ServiceRegistryController(repository);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");
        ServiceRegistryController.RegistrationRequest request =
                new ServiceRegistryController.RegistrationRequest(
                        "payment-service", "10.0.0.8", 8081, 1234, "SYSTEMD",
                        "http://10.0.0.8:8081/actuator/health",
                        "http://10.0.0.8:8081/pulseops/logs",
                        null, null, null, null, null, "file:///tmp/restart", null);

        var unauthorized = controller.register(request, null);
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatusCode());
        assertEquals("Unauthorized", unauthorized.getBody());
        assertEquals(HttpStatus.BAD_REQUEST,
                controller.register(request, "registry-key").getStatusCode());
    }

    @Test
    void registrationAcceptsAnExplicitlyConfiguredConsumerKey() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        ServiceRegistryController controller = new ServiceRegistryController(repository);
        ReflectionTestUtils.setField(controller, "apiKey", "pulseops-local-dev-key");

        assertEquals(HttpStatus.OK, controller.register(
                registration("LOCAL_JVM", null, "LOCAL_JVM:127.0.1.1:8081"),
                "pulseops-local-dev-key").getStatusCode());
    }

    @Test
    void registrationReturnsCanonicalIdWhenReusingAnExistingEndpoint() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceInstanceEntity existing =
                instance("DOCKER:original-id", "DOCKER", "172.17.0.2", 8081, "payment-container");
        when(repository.findById("payment-service")).thenReturn(Optional.empty());
        when(instances.findAllByServiceNameAndHostIpAndPortOrderByLastHeartbeatAtDesc(
                "payment-service", "172.17.0.2", 8081)).thenReturn(List.of(existing));
        ServiceRegistryController controller = new ServiceRegistryController(repository, instances);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");

        var response = controller.register(
                registration("DOCKER", "payment-container", "DOCKER:new-process-id"),
                "registry-key");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("DOCKER:original-id",
                ((Map<?, ?>) response.getBody()).get("instanceId"));
        assertEquals("DOCKER:original-id", existing.getInstanceId());
    }

    @Test
    void registrationFailsClosedWhenConsumerKeyIsNotConfigured() {
        ServiceRegistryController controller =
                new ServiceRegistryController(mock(RegisteredServiceRepository.class));

        assertEquals(HttpStatus.UNAUTHORIZED, controller.register(
                registration("LOCAL_JVM", null, "LOCAL_JVM:127.0.1.1:8081"),
                "any-supplied-key").getStatusCode());
    }

    @Test
    void registrationRejectsOffHostHealthAndLogsTargets() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        ServiceRegistryController controller = new ServiceRegistryController(repository);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");
        var offHost = new ServiceRegistryController.RegistrationRequest(
                "payment-service", "10.0.0.8", 8081, 1234, "LOCAL_JVM",
                "http://169.254.169.254:8081/actuator/health",
                "http://169.254.169.254:8081/pulseops/logs",
                null, null, "payment-host", null, null, null, "payment-instance");

        assertEquals(HttpStatus.BAD_REQUEST,
                controller.register(offHost, "registry-key").getStatusCode());
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void runtimeSwitchKeepsIndependentInstancesAndDeregistrationStopsOnlyItsInstance() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        Map<String, RegisteredServiceEntity> services = new HashMap<>();
        Map<String, RegisteredServiceInstanceEntity> records = new HashMap<>();
        when(repository.findById("payment-service"))
                .thenAnswer(invocation -> Optional.ofNullable(services.get("payment-service")));
        when(repository.save(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    RegisteredServiceEntity service = invocation.getArgument(0);
                    services.put(service.getServiceName(), service);
                    return service;
                });
        when(instances.findById(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(records.get(invocation.getArgument(0))));
        when(instances.save(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    RegisteredServiceInstanceEntity instance = invocation.getArgument(0);
                    records.put(instance.getInstanceId(), instance);
                    return instance;
                });
        when(instances.findAllByServiceNameOrderByLastHeartbeatAtDesc("payment-service"))
                .thenAnswer(invocation -> new ArrayList<>(records.values()));

        ServiceRegistryController controller = new ServiceRegistryController(repository, instances);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");
        var docker = registration("DOCKER", "payment-container", "DOCKER:payment-container");
        var local = registration("LOCAL_JVM", null, "LOCAL_JVM:127.0.1.1:8081");
        controller.register(docker, "registry-key");
        controller.register(local, "registry-key");

        assertEquals("LOCAL_JVM:127.0.1.1:8081",
                services.get("payment-service").getActiveInstanceId());
        assertEquals("UP", records.get("DOCKER:payment-container").getStatus());
        assertEquals("LOCAL_JVM", services.get("payment-service").getRuntimeType());
        assertEquals(null, services.get("payment-service").getContainerName());
        assertEquals(local.healthUrl(), services.get("payment-service").getHealthUrl());
        assertEquals(8081, services.get("payment-service").getPort());
        assertEquals("127.0.1.1", services.get("payment-service").getHostIp());

        assertEquals(HttpStatus.OK, controller.deregister(
                new ServiceRegistryController.DeregistrationRequest(
                        "payment-service", "DOCKER:payment-container"),
                "registry-key").getStatusCode());

        assertEquals("STOPPED", records.get("DOCKER:payment-container").getStatus());
        assertEquals("LOCAL_JVM:127.0.1.1:8081",
                services.get("payment-service").getActiveInstanceId());
        assertEquals("UP", services.get("payment-service").getStatus());
    }

    @Test
    void registryListsAllFreshInstancesAndMarksTheActivePrimary() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setActiveInstanceId("LOCAL_JVM:127.0.1.1:8081");
        RegisteredServiceInstanceEntity docker = instance(
                "DOCKER:payment-container", "DOCKER", "payment-host", 8081, "payment-container");
        RegisteredServiceInstanceEntity local = instance(
                "LOCAL_JVM:127.0.1.1:8081", "LOCAL_JVM", "127.0.1.1", 8081, null);
        when(repository.findAll()).thenReturn(List.of(service));
        when(repository.findById("payment-service")).thenReturn(Optional.of(service));
        when(instances.findAll()).thenReturn(List.of(docker, local));
        when(instances.findAllByServiceNameOrderByLastHeartbeatAtDesc("payment-service"))
                .thenReturn(List.of(local, docker));

        List<RegisteredServiceEntity> result =
                new ServiceRegistryController(repository, instances).services();

        assertEquals(2, result.get(0).getInstances().size());
        assertEquals("LOCAL_JVM:127.0.1.1:8081",
                result.get(0).getInstances().get(0).instanceId());
        assertEquals(true, result.get(0).getInstances().get(0).active());
        assertEquals(false, result.get(0).getInstances().get(1).active());
    }

    @Test
    void registryResponsesRedactCommandsAndInternalEndpoints() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setRestartCommand("sensitive restart command");
        service.setRestartWebhookUrl("https://ops.example/restart");
        service.setLaunchCommand("sensitive launch command");
        service.setWorkingDir("/srv/payment");
        service.setHealthUrl("http://10.0.0.8:8081/actuator/health");
        service.setLogsUrl("http://10.0.0.8:8081/pulseops/logs");
        when(repository.findAll()).thenReturn(List.of(service));

        RegisteredServiceEntity response =
        new ServiceRegistryController(repository).services().get(0);

        assertEquals(null, response.getRestartCommand());
        assertEquals(null, response.getRestartWebhookUrl());
        assertEquals(null, response.getLaunchCommand());
        assertEquals(null, response.getWorkingDir());
        assertEquals(null, response.getHealthUrl());
        assertEquals(null, response.getLogsUrl());
    }

    @Test
    void logsProxyRejectsDifferentOriginFromRegisteredHealthEndpoint() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setHealthUrl("http://10.0.0.8:8081/actuator/health");
        service.setLogsUrl("http://169.254.169.254/latest/meta-data");
        when(repository.findById("payment-service")).thenReturn(Optional.of(service));

        var response = new ServiceRegistryController(repository).logs("payment-service");

        assertEquals(HttpStatus.BAD_GATEWAY, response.getStatusCode());
        assertEquals("Logs endpoint is unavailable", response.getBody());
    }

    @Test
    void registryHidesExpiredInstancesWithoutMaskingCrashDetection() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setActiveInstanceId("LOCAL_JVM:127.0.0.1:8081");
        RegisteredServiceInstanceEntity stoppedDocker = instance(
                "DOCKER:payment-container", "DOCKER", "payment-host", 8081, "payment-container");
        stoppedDocker.setLastHeartbeatAt(Instant.now().minusSeconds(40));
        RegisteredServiceInstanceEntity local = instance(
                "LOCAL_JVM:127.0.0.1:8081", "LOCAL_JVM", "127.0.0.1", 8081, null);
        when(repository.findAll()).thenReturn(List.of(service));
        when(repository.findById("payment-service")).thenReturn(Optional.of(service));
        when(instances.findAll()).thenReturn(List.of(stoppedDocker, local));
        when(instances.findAllByServiceNameOrderByLastHeartbeatAtDesc("payment-service"))
                .thenReturn(List.of(local, stoppedDocker));

        List<RegisteredServiceEntity> result =
                new ServiceRegistryController(repository, instances).services();

        assertEquals("UP", stoppedDocker.getStatus());
        assertEquals("LOCAL_JVM:127.0.0.1:8081", service.getActiveInstanceId());
        assertEquals(List.of("LOCAL_JVM:127.0.0.1:8081"),
                result.get(0).getInstances().stream()
                        .map(com.pulseops.brainservice.dto.ServiceInstanceSummary::instanceId)
                        .toList());
    }

    @Test
    void deregisterClearsInstanceFailuresInIncidentDetector() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceInstanceEntity instance = instance(
                "LOCAL_JVM:orders:1", "LOCAL_JVM", "127.0.0.1", 8081, null);
        instance.setServiceName("orders-api");
        when(instances.findById("LOCAL_JVM:orders:1")).thenReturn(Optional.of(instance));
        when(repository.findById("orders-api")).thenReturn(Optional.empty());

        com.pulseops.brainservice.engine.IncidentDetector detector =
                mock(com.pulseops.brainservice.engine.IncidentDetector.class);
        ServiceRegistryController controller =
                new ServiceRegistryController(repository, instances);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");
        ReflectionTestUtils.setField(controller, "incidentDetector", detector);

        var response = controller.deregister(
                new ServiceRegistryController.DeregistrationRequest(
                        "orders-api", "LOCAL_JVM:orders:1"),
                "registry-key");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        verify(detector).clearInstanceFailures("orders-api", "LOCAL_JVM:orders:1");
    }

    @Test
    void deregisterStopsOrphanedSamePortLocalJvmInstanceWhenServiceBecomesStopped() {
        RegisteredServiceRepository repository = mock(RegisteredServiceRepository.class);
        RegisteredServiceInstanceRepository instances =
                mock(RegisteredServiceInstanceRepository.class);
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("independent-orders-consumer");
        service.setActiveInstanceId("SYSTEMD:host:8089");
        service.setStatus("UP");

        RegisteredServiceInstanceEntity systemd = instance(
                "SYSTEMD:host:8089", "SYSTEMD", "127.0.1.1", 8089, null);
        systemd.setServiceName("independent-orders-consumer");
        systemd.setPid(9543);

        RegisteredServiceInstanceEntity orphanLocal = instance(
                "LOCAL_JVM:localhost:8089", "LOCAL_JVM", "127.0.0.1", 8089, null);
        orphanLocal.setServiceName("independent-orders-consumer");
        orphanLocal.setPid(0);
        orphanLocal.setStatus("DOWN");

        when(repository.findById("independent-orders-consumer")).thenReturn(Optional.of(service));
        when(instances.findById("SYSTEMD:host:8089")).thenReturn(Optional.of(systemd));
        when(instances.findAllByServiceNameOrderByLastHeartbeatAtDesc("independent-orders-consumer"))
                .thenReturn(List.of(systemd, orphanLocal));

        ServiceRegistryController controller = new ServiceRegistryController(repository, instances);
        ReflectionTestUtils.setField(controller, "apiKey", "registry-key");

        var response = controller.deregister(
                new ServiceRegistryController.DeregistrationRequest(
                        "independent-orders-consumer", "SYSTEMD:host:8089"),
                "registry-key");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("STOPPED", systemd.getStatus());
        assertEquals("STOPPED", orphanLocal.getStatus());
        assertEquals("STOPPED", service.getStatus());
    }

    private ServiceRegistryController.RegistrationRequest registration(
            String runtimeType, String containerName, String instanceId) {
        String hostIp = "DOCKER".equals(runtimeType) ? "172.17.0.2" : "127.0.1.1";
        return new ServiceRegistryController.RegistrationRequest(
                "payment-service", hostIp, 8081, 1234, runtimeType,
                "http://" + hostIp + ":8081/actuator/health",
                "http://" + hostIp + ":8081/pulseops/logs",
                null, null, hostIp, containerName, null, null, instanceId);
    }

    private RegisteredServiceInstanceEntity instance(
            String id, String runtimeType, String host, int port, String container) {
        RegisteredServiceInstanceEntity instance = new RegisteredServiceInstanceEntity();
        instance.setInstanceId(id);
        instance.setServiceName("payment-service");
        instance.setRuntimeType(runtimeType);
        instance.setHost(host);
        instance.setHostIp(host);
        instance.setPort(port);
        instance.setContainerName(container);
        instance.setHealthUrl("http://127.0.0.1:8081/actuator/health");
        instance.setLogsUrl("http://127.0.0.1:8081/pulseops/logs");
        instance.setStatus("UP");
        instance.setLastHeartbeatAt(Instant.now());
        return instance;
    }
}
