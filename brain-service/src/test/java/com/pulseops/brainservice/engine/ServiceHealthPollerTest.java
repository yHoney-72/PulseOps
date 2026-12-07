package com.pulseops.brainservice.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.dto.EvidenceBundle;
import com.pulseops.brainservice.repository.IncidentRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.service.IncidentPersistenceService;
import com.pulseops.brainservice.service.McpOperationsService;
import com.pulseops.brainservice.engine.IncidentRegistry;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.*;

class ServiceHealthPollerTest {

    @Test
    void detectedIncidentMayBeDiagnosedButNeverExecutesAutomaticRemediation() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            byte[] body = "{\"status\":\"DOWN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setHealthUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/health");
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findAll()).thenReturn(List.of(service));
            when(serviceRepository.findById("payment-service"))
                    .thenReturn(java.util.Optional.of(service));

            IncidentDetector detector = mock(IncidentDetector.class);
            when(detector.evaluateHealth(
                    "payment-service", "payment-service", "DOWN")).thenReturn(true);
            IncidentRegistry registry = mock(IncidentRegistry.class);
            IncidentRegistry.ActiveIncident activeIncident = new IncidentRegistry.ActiveIncident(
                    "INC-NO-ACTION", "payment-service", "HIGH", "Health failure", Instant.now());
            when(registry.getActiveIncident("payment-service"))
                    .thenReturn(java.util.Optional.of(activeIncident));
            EvidenceCollectorService evidenceCollector = mock(EvidenceCollectorService.class);
            when(evidenceCollector.collectEvidence(activeIncident)).thenReturn(new EvidenceBundle(
                    activeIncident.incidentId(), activeIncident.serviceName(), "HIGH",
                    "DOWN", "health endpoint reported DOWN", Map.of(), Map.of(), Instant.now()));
            AutonomousDiagnosisEngine diagnosisEngine = mock(AutonomousDiagnosisEngine.class);
            when(diagnosisEngine.analyzeIncident(any()))
                    .thenReturn(new com.pulseops.brainservice.dto.DiagnosisResponse());
            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class), detector, registry, evidenceCollector,
                    diagnosisEngine, serviceRepository, new ObjectMapper());

            poller.pollMonitoredServices();

            verify(diagnosisEngine).analyzeIncident(any());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void newUncaughtExceptionTriggersAnIncidentEvenWhenHealthIsUpAndIsDeduplicated() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setHostIp("127.0.0.1");
            service.setHost("localhost");
            service.setPort(port);
            service.setRuntimeType("LOCAL_JVM");
            service.setHealthUrl("http://127.0.0.1:" + port + "/actuator/health");
            service.setLogsUrl("http://127.0.0.1:" + port + "/pulseops/logs");
            service.setStatus("UP");

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findAll()).thenReturn(List.of(service));
            IncidentDetector detector = mock(IncidentDetector.class);
            when(detector.evaluateException(
                    eq("payment-service"), eq("payment-service"), any())).thenReturn(true, false);
            EvidenceCollectorService evidenceCollector = mock(EvidenceCollectorService.class);
            when(evidenceCollector.getLatestException(service)).thenReturn(Map.of(
                    "timestamp", "2026-11-27T12:00:00Z",
                    "exceptionType", "java.lang.NullPointerException",
                    "className", "com.pulseops.paymentservice.controller.PaymentController",
                    "methodName", "calculateProcessingFee",
                    "lineNumber", 23,
                    "message", "amount is null"));

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class), detector, mock(IncidentRegistry.class),
                    evidenceCollector, mock(AutonomousDiagnosisEngine.class),
                    serviceRepository, new ObjectMapper());

            poller.pollMonitoredServices();
            poller.pollMonitoredServices();

            verify(detector, times(1)).evaluateException(
                    eq("payment-service"), eq("payment-service"), any());
            verify(detector, times(2)).evaluateHealth(
                    "payment-service", "payment-service", "UP");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void healthChecksAllFreshRuntimeInstances() throws Exception {
        AtomicInteger activeHealthChecks = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            activeHealthChecks.incrementAndGet();
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            RegisteredServiceEntity primary = new RegisteredServiceEntity();
            primary.setServiceName("payment-service");
            primary.setHostIp("127.0.0.1");
            primary.setHost("127.0.0.1");
            primary.setPort(port);
            primary.setRuntimeType("LOCAL_JVM");
            primary.setActiveInstanceId("LOCAL_JVM:127.0.0.1:" + port);
            primary.setHealthUrl("http://127.0.0.1:" + port + "/actuator/health");
            primary.setLogsUrl("http://127.0.0.1:" + port + "/pulseops/logs");
            primary.setStatus("UP");

            RegisteredServiceInstanceEntity oldDocker = instance(
                    "DOCKER:payment-container", "DOCKER", port, primary.getHealthUrl());
            RegisteredServiceInstanceEntity local = instance(
                    primary.getActiveInstanceId(), "LOCAL_JVM", port, primary.getHealthUrl());
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service")).thenReturn(
                    java.util.Optional.of(primary));
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);
            when(instanceRepository.findAll()).thenReturn(List.of(oldDocker, local));
            when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                    any(Instant.class), eq("STOPPED"))).thenReturn(List.of(oldDocker, local));

            IncidentDetector detector = mock(IncidentDetector.class);
            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    detector,
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals(2, activeHealthChecks.get());
            verify(detector).evaluateHealth("payment-service",
                    primary.getActiveInstanceId(), "UP");
            verify(detector).evaluateHealth("payment-service", oldDocker.getInstanceId(), "UP");
            assertEquals("UP", oldDocker.getStatus());
            assertEquals("HEALTHY", oldDocker.getHealthState());
            org.junit.jupiter.api.Assertions.assertNotNull(oldDocker.getHealthCheckedAt());
            assertEquals("HEALTHY", local.getHealthState());
            org.junit.jupiter.api.Assertions.assertNotNull(local.getHealthCheckedAt());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failedHealthRequestRecordsUnreachableEvidence() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            String instanceId = "LOCAL_JVM:127.0.0.1:" + port;
            RegisteredServiceInstanceEntity instance = instance(
                    instanceId, "LOCAL_JVM", port,
                    "http://127.0.0.1:" + port + "/actuator/health");
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setRuntimeType("LOCAL_JVM");
            service.setActiveInstanceId(instanceId);

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service"))
                    .thenReturn(java.util.Optional.of(service));
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);
            when(instanceRepository.findAll()).thenReturn(List.of(instance));
            when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                    any(Instant.class), eq("STOPPED"))).thenReturn(List.of(instance));
            IncidentDetector detector = mock(IncidentDetector.class);

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    detector,
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals("UNREACHABLE", instance.getHealthState());
            org.junit.jupiter.api.Assertions.assertNotNull(instance.getHealthCheckedAt());
            assertEquals("DOWN", instance.getStatus());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void expiredOldRuntimeIsRetiredWhenNewerRuntimeIsLive() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            String localId = "LOCAL_JVM:127.0.0.1:" + port;
            RegisteredServiceEntity primary = new RegisteredServiceEntity();
            primary.setServiceName("payment-service");
            primary.setHostIp("127.0.0.1");
            primary.setHost("127.0.0.1");
            primary.setPort(port);
            primary.setRuntimeType("LOCAL_JVM");
            primary.setActiveInstanceId(localId);
            primary.setHealthUrl("http://127.0.0.1:" + port + "/actuator/health");
            primary.setLogsUrl("http://127.0.0.1:" + port + "/pulseops/logs");
            primary.setStatus("UP");

            RegisteredServiceInstanceEntity oldDocker = instance(
                    "DOCKER:payment-container", "DOCKER", port, primary.getHealthUrl());
            oldDocker.setLastHeartbeatAt(Instant.now().minusSeconds(40));
            RegisteredServiceInstanceEntity local = instance(
                    localId, "LOCAL_JVM", port, primary.getHealthUrl());
            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service"))
                    .thenReturn(java.util.Optional.of(primary));
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);
            when(instanceRepository.findAll()).thenReturn(List.of(oldDocker, local));
            when(instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                    "payment-service")).thenReturn(List.of(local, oldDocker));
            when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                    any(Instant.class), eq("STOPPED"))).thenReturn(List.of(local));

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    mock(IncidentDetector.class),
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals("STOPPED", oldDocker.getStatus());
            assertEquals(localId, primary.getActiveInstanceId());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void expiredActiveHeartbeatIsTreatedAsCrashRatherThanIntentionalStop() {
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName("payment-service");
        service.setActiveInstanceId("DOCKER:payment-container");
        service.setRuntimeType("DOCKER");
        service.setStatus("UP");
        RegisteredServiceInstanceEntity crashed = instance(
                "DOCKER:payment-container", "DOCKER", 8081,
                "http://127.0.0.1:8081/actuator/health");
        crashed.setLastHeartbeatAt(Instant.now().minusSeconds(40));
        RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
        when(serviceRepository.findById("payment-service"))
                .thenReturn(java.util.Optional.of(service));
        RegisteredServiceInstanceRepository instanceRepository =
                mock(RegisteredServiceInstanceRepository.class);
        when(instanceRepository.findAll()).thenReturn(List.of(crashed));
        when(instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                "payment-service")).thenReturn(List.of(crashed));
        when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                any(Instant.class), eq("STOPPED"))).thenReturn(List.of());
        IncidentDetector detector = mock(IncidentDetector.class);

        ServiceHealthPoller poller = new ServiceHealthPoller(
                mock(McpOperationsService.class),
                detector,
                mock(IncidentRegistry.class),
                mock(EvidenceCollectorService.class),
                mock(AutonomousDiagnosisEngine.class),
                serviceRepository,
                instanceRepository,
                new ObjectMapper());

        poller.pollMonitoredServices();

        assertEquals("DOWN", crashed.getStatus());
        assertEquals("DOWN", service.getStatus());
        assertEquals("DOCKER:payment-container", service.getActiveInstanceId());
        verify(detector).evaluateHealth(
                "payment-service", crashed.getInstanceId(),
                "DOWN: registered instance heartbeat expired");
    }

    @Test
    void dockerInstanceIsNotReplacedByUnregisteredLocalJvmOnTheSamePort() throws Exception {
        HttpServer localService = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        localService.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        localService.createContext("/pulseops/runtime", exchange -> {
            byte[] body = "{\"serviceName\":\"payment-service\","
                    .concat("\"runtimeType\":\"LOCAL_JVM\",\"pid\":4321}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        localService.start();

        try {
            int port = localService.getAddress().getPort();
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setHostIp("172.17.0.2");
            service.setHost("payment-container");
            service.setPort(port);
            service.setPid(12);
            service.setRuntimeType("DOCKER");
            service.setContainerName("payment-container");
            service.setRestartCommand("docker restart payment-container");
            service.setHealthUrl("http://172.17.0.2:" + port + "/actuator/health");
            service.setLogsUrl("http://172.17.0.2:" + port + "/pulseops/logs");
            service.setStatus("DOWN");
            service.setActiveInstanceId("DOCKER:payment-container");
            service.setApprovalRequired(true);

            RegisteredServiceInstanceEntity docker = instance(
                    "DOCKER:payment-container", "DOCKER", port, service.getHealthUrl());
            docker.setHostIp("172.17.0.2");
            docker.setHost("payment-container");
            docker.setContainerName("payment-container");
            docker.setRestartCommand("docker restart payment-container");
            docker.setLastHeartbeatAt(Instant.now().minusSeconds(40));

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service"))
                    .thenReturn(java.util.Optional.of(service));
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);
            Map<String, RegisteredServiceInstanceEntity> records = new HashMap<>();
            records.put(docker.getInstanceId(), docker);
            when(instanceRepository.findAll()).thenAnswer(invocation -> List.copyOf(records.values()));
            when(instanceRepository.findById(anyString()))
                    .thenAnswer(invocation -> java.util.Optional.ofNullable(
                            records.get(invocation.getArgument(0))));
            when(instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                    "payment-service")).thenAnswer(invocation -> List.copyOf(records.values()));
            when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                    any(Instant.class), eq("STOPPED"))).thenReturn(List.of());
            when(instanceRepository.save(any())).thenAnswer(invocation -> {
                RegisteredServiceInstanceEntity saved = invocation.getArgument(0);
                records.put(saved.getInstanceId(), saved);
                return saved;
            });

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    mock(IncidentDetector.class),
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals("DOCKER", service.getRuntimeType());
            assertEquals("payment-container", service.getHost());
            assertEquals("172.17.0.2", service.getHostIp());
            assertEquals(port, service.getPort());
            assertEquals("payment-container", service.getContainerName());
            assertEquals("DOWN", service.getStatus());
            assertEquals("DOCKER:payment-container", service.getActiveInstanceId());
            assertEquals("DOWN", docker.getStatus());
            assertEquals(false, records.containsKey("LOCAL_JVM:localhost:" + port));
            assertEquals(true, service.isApprovalRequired());
        } finally {
            localService.stop(0);
        }
    }

    @Test
    void successfulHttpHealthResponseWithDownPayloadIsRecordedAsDown() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/health", exchange -> {
            byte[] body = "{\"status\":\"DOWN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setHealthUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/health");
            service.setStatus("UP");
            service.setLastHeartbeat(Instant.now());

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            IncidentDetector incidentDetector = mock(IncidentDetector.class);
            when(serviceRepository.findAll()).thenReturn(List.of(service));
            when(incidentDetector.evaluateHealth(
                    "payment-service", "payment-service", "DOWN")).thenReturn(false);

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    incidentDetector,
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals("DOWN", service.getStatus());
            verify(incidentDetector).evaluateHealth(
                    "payment-service", "payment-service", "DOWN");
            verify(serviceRepository).save(service);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void consecutiveDownPollsPersistOnlyOneIncidentForService() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"DOWN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/pulseops/runtime", exchange -> {
            byte[] body = "{\"pid\":123,\"runtimeType\":\"DOCKER\","
                    .concat("\"heapUsedMb\":10,\"heapMaxMb\":100,\"activeThreads\":1}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            String serviceName = "payment-service";
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName(serviceName);
            service.setHealthUrl("http://127.0.0.1:" + server.getAddress().getPort()
                    + "/actuator/health");
            service.setStatus("UP");

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findAll()).thenReturn(List.of(service));
            IncidentRepository incidentRepository = mock(IncidentRepository.class);
            Map<String, com.pulseops.brainservice.entity.IncidentEntity> incidents = new HashMap<>();
            when(incidentRepository.findByServiceName(serviceName))
                    .thenAnswer(invocation -> List.copyOf(incidents.values()));
            when(incidentRepository.findByIncidentId(any()))
                    .thenAnswer(invocation -> java.util.Optional.ofNullable(
                            incidents.get(invocation.getArgument(0))));
            when(incidentRepository.findForUpdateByIncidentId(any()))
                    .thenAnswer(invocation -> java.util.Optional.ofNullable(
                            incidents.get(invocation.getArgument(0))));
            when(incidentRepository.save(any())).thenAnswer(invocation -> {
                com.pulseops.brainservice.entity.IncidentEntity incident =
                        invocation.getArgument(0);
                incidents.put(incident.getIncidentId(), incident);
                return incident;
            });
            IncidentPersistenceService persistence = new IncidentPersistenceService(
                    incidentRepository, serviceRepository);
            IncidentRegistry registry = new IncidentRegistry();
            org.springframework.test.util.ReflectionTestUtils.setField(
                    registry, "persistenceService", persistence);
            IncidentDetector detector = new IncidentDetector(registry, persistence);
            EvidenceCollectorService evidenceCollector = mock(EvidenceCollectorService.class);
            when(evidenceCollector.collectEvidence(any())).thenAnswer(invocation -> {
                IncidentRegistry.ActiveIncident incident = invocation.getArgument(0);
                return new EvidenceBundle(
                        incident.incidentId(), serviceName, incident.severity(), "DOWN",
                        "", Map.of(), Map.of(), Instant.now());
            });

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    detector,
                    registry,
                    evidenceCollector,
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();
            poller.pollMonitoredServices();

            assertEquals(1, incidents.size());
            assertEquals("INVESTIGATING",
                    incidents.values().iterator().next().getStatus());
            verify(evidenceCollector, times(1)).collectEvidence(any());
        } finally {
            server.stop(0);
        }
    }

    private RegisteredServiceInstanceEntity instance(
            String instanceId, String runtimeType, int port, String healthUrl) {
        RegisteredServiceInstanceEntity instance = new RegisteredServiceInstanceEntity();
        instance.setInstanceId(instanceId);
        instance.setServiceName("payment-service");
        instance.setHostIp("127.0.0.1");
        instance.setHost("127.0.0.1");
        instance.setPort(port);
        instance.setRuntimeType(runtimeType);
        instance.setHealthUrl(healthUrl);
        instance.setLogsUrl("http://127.0.0.1:" + port + "/pulseops/logs");
        instance.setStatus("UP");
        instance.setLastHeartbeatAt(Instant.now());
        return instance;
    }

    @Test
    void deadDockerPrimaryFailsOverToHealthyStandbyWithoutCreatingHealthIncident() throws Exception {
        HttpServer standbyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        standbyServer.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        standbyServer.start();

        java.net.ServerSocket deadSocket = new java.net.ServerSocket(0);
        int deadPort = deadSocket.getLocalPort();
        deadSocket.close();

        try {
            int standbyPort = standbyServer.getAddress().getPort();
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("payment-service");
            service.setHostIp("172.18.0.2");
            service.setPort(deadPort);
            service.setRuntimeType("DOCKER");
            service.setActiveInstanceId("DOCKER:pulseops-payment");
            service.setHealthUrl("http://127.0.0.1:" + deadPort + "/actuator/health");
            service.setLogsUrl("http://127.0.0.1:" + deadPort + "/pulseops/logs");
            service.setStatus("UP");

            RegisteredServiceInstanceEntity deadDocker = instance(
                    "DOCKER:pulseops-payment", "DOCKER", deadPort,
                    "http://127.0.0.1:" + deadPort + "/actuator/health");
            RegisteredServiceInstanceEntity healthyStandby = instance(
                    "SYSTEMD:standby:" + standbyPort, "SYSTEMD", standbyPort,
                    "http://127.0.0.1:" + standbyPort + "/actuator/health");

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findById("payment-service"))
                    .thenReturn(java.util.Optional.of(service));
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);
            when(instanceRepository.findAll()).thenReturn(List.of(deadDocker, healthyStandby));
            when(instanceRepository.findAllByLastHeartbeatAtAfterAndStatusNot(
                    any(Instant.class), eq("STOPPED"))).thenReturn(List.of(deadDocker, healthyStandby));
            when(instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc("payment-service"))
                    .thenReturn(List.of(deadDocker, healthyStandby));

            IncidentDetector detector = mock(IncidentDetector.class);
            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    detector,
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            poller.pollMonitoredServices();

            assertEquals("SYSTEMD:standby:" + standbyPort, service.getActiveInstanceId());
            assertEquals("UP", service.getStatus());
            assertEquals("DOWN", deadDocker.getStatus());
            assertEquals("UNREACHABLE", deadDocker.getHealthState());
            verify(detector).clearInstanceFailures("payment-service", "DOCKER:pulseops-payment");
            verify(detector, never()).evaluateHealth(
                    eq("payment-service"), eq("DOCKER:pulseops-payment"), any());
        } finally {
            standbyServer.stop(0);
        }
    }

    @Test
    void samePidInstanceOnShuttingDownPortDoesNotCreateDuplicateLocalJvmInstance() throws Exception {
        HttpServer localServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        localServer.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        localServer.createContext("/pulseops/runtime", exchange -> {
            byte[] body = "{\"serviceName\":\"independent-orders-consumer\",\"pid\":998877}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        localServer.start();

        try {
            int port = localServer.getAddress().getPort();
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("independent-orders-consumer");
            service.setActiveInstanceId("SYSTEMD:host:" + port);
            service.setRuntimeType("SYSTEMD");
            service.setPid(998877);
            service.setPort(port);
            service.setStatus("UP");

            RegisteredServiceInstanceEntity systemd = instance(
                    "SYSTEMD:host:" + port, "SYSTEMD", port,
                    "http://127.0.0.1:" + port + "/actuator/health");
            systemd.setServiceName("independent-orders-consumer");
            systemd.setPid(998877);

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            RegisteredServiceInstanceRepository instanceRepository =
                    mock(RegisteredServiceInstanceRepository.class);

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class),
                    mock(IncidentDetector.class),
                    mock(IncidentRegistry.class),
                    mock(EvidenceCollectorService.class),
                    mock(AutonomousDiagnosisEngine.class),
                    serviceRepository,
                    instanceRepository,
                    new ObjectMapper());

            Boolean promoted = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                    poller, "promoteLocalInstance", service, systemd);

            assertEquals(Boolean.FALSE, promoted);
            verify(instanceRepository, never()).save(any());
        } finally {
            localServer.stop(0);
        }
    }

    @Test
    void diagnosedCodeFixIncidentQueuesForCoPilotApprovalWithoutAutoExecuting() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            byte[] body = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        try {
            int port = server.getAddress().getPort();
            RegisteredServiceEntity service = new RegisteredServiceEntity();
            service.setServiceName("order-service");
            service.setHealthUrl("http://127.0.0.1:" + port + "/actuator/health");
            service.setStatus("UP");
            service.setAutoHealEnabled(true);
            service.setApprovalRequired(true);

            RegisteredServiceRepository serviceRepository = mock(RegisteredServiceRepository.class);
            when(serviceRepository.findAll()).thenReturn(List.of(service));
            when(serviceRepository.findById("order-service"))
                    .thenReturn(java.util.Optional.of(service));

            IncidentDetector detector = mock(IncidentDetector.class);
            when(detector.evaluateException(eq("order-service"), eq("order-service"), any()))
                    .thenReturn(true);
            IncidentRegistry registry = mock(IncidentRegistry.class);
            IncidentRegistry.ActiveIncident activeIncident = new IncidentRegistry.ActiveIncident(
                    "INC-CODEFIX1", "order-service", "HIGH",
                    "Uncaught exception detected: NullPointerException", Instant.now());
            when(registry.getActiveIncident("order-service", IncidentRegistry.TRIGGER_EXCEPTION))
                    .thenReturn(java.util.Optional.of(activeIncident));

            EvidenceCollectorService evidenceCollector = mock(EvidenceCollectorService.class);
            when(evidenceCollector.getLatestException(service)).thenReturn(Map.of(
                    "timestamp", "2026-12-06T12:00:00Z",
                    "exceptionType", "java.lang.NullPointerException",
                    "className", "com.pulseops.orderservice.controller.OrderController",
                    "methodName", "test",
                    "lineNumber", 42,
                    "message", "null value"));
            when(evidenceCollector.collectEvidence(activeIncident)).thenReturn(new EvidenceBundle(
                    "INC-CODEFIX1", "order-service", "HIGH", "UP", "", Map.of(), Map.of(), Instant.now()));

            com.pulseops.brainservice.dto.DiagnosisResponse diagnosis =
                    new com.pulseops.brainservice.dto.DiagnosisResponse();
            diagnosis.setHasCodeFix(true);
            diagnosis.setRootCause("Missing null check");
            AutonomousDiagnosisEngine diagnosisEngine = mock(AutonomousDiagnosisEngine.class);
            when(diagnosisEngine.analyzeIncident(any())).thenReturn(diagnosis);

            ActionPolicyEngine policyEngine = new ActionPolicyEngine(serviceRepository);
            org.springframework.test.util.ReflectionTestUtils.setField(
                    policyEngine, "allowedServices", "order-service");
            IncidentPersistenceService persistenceService = mock(IncidentPersistenceService.class);

            ServiceHealthPoller poller = new ServiceHealthPoller(
                    mock(McpOperationsService.class), detector, registry,
                    evidenceCollector, diagnosisEngine, serviceRepository, new ObjectMapper());
            org.springframework.test.util.ReflectionTestUtils.setField(
                    poller, "actionPolicyEngine", policyEngine);
            org.springframework.test.util.ReflectionTestUtils.setField(
                    poller, "persistenceService", persistenceService);

            poller.pollMonitoredServices();

            verify(persistenceService).markInvestigationAwaitingApproval(
                    eq("INC-CODEFIX1"), eq("CODE_FIX"), org.mockito.ArgumentMatchers.contains("Co-Pilot approval"));
        } finally {
            server.stop(0);
        }
    }
}
