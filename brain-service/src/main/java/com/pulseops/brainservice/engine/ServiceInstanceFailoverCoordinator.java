package com.pulseops.brainservice.engine;

import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import java.time.Instant;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ServiceInstanceFailoverCoordinator {

    private static final Logger log =
            LoggerFactory.getLogger(ServiceInstanceFailoverCoordinator.class);

    private final RegisteredServiceRepository registeredServiceRepository;
    private final RegisteredServiceInstanceRepository instanceRepository;
    private final IncidentDetector incidentDetector;
    private final ServiceProbeClient probeClient;

    ServiceInstanceFailoverCoordinator(
            RegisteredServiceRepository registeredServiceRepository,
            RegisteredServiceInstanceRepository instanceRepository,
            IncidentDetector incidentDetector,
            ServiceProbeClient probeClient) {
        this.registeredServiceRepository = registeredServiceRepository;
        this.instanceRepository = instanceRepository;
        this.incidentDetector = incidentDetector;
        this.probeClient = probeClient;
    }

    RegisteredServiceEntity serviceSnapshot(RegisteredServiceInstanceEntity instance) {
        RegisteredServiceEntity service = new RegisteredServiceEntity();
        service.setServiceName(instance.getServiceName());
        service.setHostIp(instance.getHostIp());
        service.setHost(instance.getHost());
        service.setPort(instance.getPort());
        service.setPid(instance.getPid());
        service.setRuntimeType(instance.getRuntimeType());
        service.setContainerName(instance.getContainerName());
        service.setRestartCommand(instance.getRestartCommand());
        service.setRestartWebhookUrl(instance.getRestartWebhookUrl());
        service.setHealthUrl(instance.getHealthUrl());
        service.setLogsUrl(instance.getLogsUrl());
        service.setWorkingDir(instance.getWorkingDir());
        service.setLaunchCommand(instance.getLaunchCommand());
        service.setStatus(instance.getStatus());
        service.setLastHeartbeat(instance.getLastHeartbeatAt());
        service.setActiveInstanceId(instance.getInstanceId());
        return service;
    }

    void copyInstanceSnapshot(
            RegisteredServiceInstanceEntity instance, RegisteredServiceEntity service) {
        RegisteredServiceEntity snapshot = serviceSnapshot(instance);
        service.setHostIp(snapshot.getHostIp());
        service.setHost(snapshot.getHost());
        service.setPort(snapshot.getPort());
        service.setPid(snapshot.getPid());
        service.setRuntimeType(snapshot.getRuntimeType());
        service.setJavaVersion(snapshot.getJavaVersion());
        service.setJavaVendor(snapshot.getJavaVendor());
        service.setContainerName(snapshot.getContainerName());
        service.setRestartCommand(snapshot.getRestartCommand());
        service.setRestartWebhookUrl(snapshot.getRestartWebhookUrl());
        service.setHealthUrl(snapshot.getHealthUrl());
        service.setLogsUrl(snapshot.getLogsUrl());
        service.setWorkingDir(snapshot.getWorkingDir());
        service.setLaunchCommand(snapshot.getLaunchCommand());
        service.setStatus(snapshot.getStatus());
        service.setLastHeartbeat(snapshot.getLastHeartbeat());
        service.setActiveInstanceId(snapshot.getActiveInstanceId());
    }

    RegisteredServiceInstanceEntity findLiveHealthyAlternative(
            String serviceName, String failingInstanceId, Instant cutoff, String apiKey) {
        for (RegisteredServiceInstanceEntity candidate : instanceRepository
                .findAllByServiceNameOrderByLastHeartbeatAtDesc(serviceName)) {
            if (candidate.getInstanceId().equals(failingInstanceId)
                    || "STOPPED".equalsIgnoreCase(candidate.getStatus())
                    || candidate.getLastHeartbeatAt() == null
                    || candidate.getLastHeartbeatAt().isBefore(cutoff)) {
                continue;
            }
            try {
                if (ServiceProbeClient.isHealthy(
                        probeClient.probeHealth(candidate.getHealthUrl(), apiKey))) {
                    return candidate;
                }
            } catch (Exception ignored) {
                log.debug("Candidate replica '{}' for '{}' is also unreachable during failover check",
                        candidate.getInstanceId(), serviceName);
            }
        }
        return null;
    }

    void retireStaleInstances(
            long instanceTimeoutMs,
            String apiKey,
            String eurekaUrl,
            Consumer<RegisteredServiceInstanceEntity> onHeartbeatExpiredDown) {
        Instant cutoff = Instant.now().minusMillis(Math.max(1, instanceTimeoutMs));
        for (RegisteredServiceInstanceEntity instance : instanceRepository.findAll()) {
            if ("STOPPED".equalsIgnoreCase(instance.getStatus())
                    || (instance.getLastHeartbeatAt() != null
                    && !instance.getLastHeartbeatAt().isBefore(cutoff))) {
                continue;
            }
            RegisteredServiceEntity service = registeredServiceRepository
                    .findById(instance.getServiceName()).orElse(null);
            boolean primary = service != null
                    && instance.getInstanceId().equals(service.getActiveInstanceId());
            RegisteredServiceInstanceEntity liveAlternative =
                    instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                                    instance.getServiceName()).stream()
                            .filter(candidate -> !candidate.getInstanceId()
                                    .equals(instance.getInstanceId()))
                            .filter(candidate ->
                                    !"STOPPED".equalsIgnoreCase(candidate.getStatus()))
                            .filter(candidate -> candidate.getLastHeartbeatAt() != null
                                    && !candidate.getLastHeartbeatAt().isBefore(cutoff))
                            .findFirst()
                            .orElse(null);

            if (liveAlternative != null || !primary
                    || (service != null && "STOPPED".equalsIgnoreCase(service.getStatus()))) {
                incidentDetector.clearInstanceFailures(
                        instance.getServiceName(), instance.getInstanceId());
                instance.setStatus("STOPPED");
                instanceRepository.save(instance);
                if (primary && service != null && liveAlternative != null) {
                    copyInstanceSnapshot(liveAlternative, service);
                    registeredServiceRepository.save(service);
                }
                continue;
            }

            if (service != null && promoteLocalInstance(service, instance, apiKey, eurekaUrl)) {
                incidentDetector.clearInstanceFailures(
                        instance.getServiceName(), instance.getInstanceId());
                instance.setStatus("STOPPED");
                instanceRepository.save(instance);
                continue;
            }

            instance.setStatus("DOWN");
            instanceRepository.save(instance);
            if (service != null) {
                service.setStatus("DOWN");
                registeredServiceRepository.save(service);
                if (incidentDetector.evaluateHealth(
                        instance.getServiceName(), instance.getInstanceId(),
                        "DOWN: registered instance heartbeat expired")) {
                    onHeartbeatExpiredDown.accept(instance);
                }
            }
        }
    }

    boolean promoteLocalInstance(
            RegisteredServiceEntity service,
            RegisteredServiceInstanceEntity staleInstance,
            String apiKey,
            String eurekaUrl) {
        if ("DOCKER".equalsIgnoreCase(staleInstance.getRuntimeType())
                || "STOPPED".equalsIgnoreCase(staleInstance.getStatus())
                || (service != null && "STOPPED".equalsIgnoreCase(service.getStatus()))) {
            return false;
        }
        int port = staleInstance.getPort();
        if (port <= 0) {
            return false;
        }
        String baseUrl = "http://localhost:" + port;
        String localHealthUrl = baseUrl + "/actuator/health";
        try {
            if (!ServiceProbeClient.isHealthy(probeClient.probeHealth(localHealthUrl, apiKey))
                    || !probeClient.matchesServiceIdentity(
                            baseUrl, service.getServiceName(), port,
                            staleInstance.getPid(), apiKey, eurekaUrl)) {
                return false;
            }

            String instanceId = "LOCAL_JVM:localhost:" + port;
            RegisteredServiceInstanceEntity local = instanceRepository.findById(instanceId)
                    .orElseGet(RegisteredServiceInstanceEntity::new);
            local.setInstanceId(instanceId);
            local.setServiceName(service.getServiceName());
            local.setHostIp("127.0.0.1");
            local.setHost("localhost");
            local.setPort(port);
            local.setPid(0);
            local.setRuntimeType("LOCAL_JVM");
            local.setContainerName(null);
            local.setRestartCommand(null);
            local.setRestartWebhookUrl(null);
            local.setHealthUrl(localHealthUrl);
            local.setLogsUrl(baseUrl + "/pulseops/logs");
            local.setWorkingDir(null);
            local.setLaunchCommand(null);
            local.setStatus("UP");
            local.setLastHeartbeatAt(Instant.now());
            local.setHealthState("HEALTHY");
            local.setHealthCheckedAt(Instant.now());
            instanceRepository.save(local);

            staleInstance.setStatus("STOPPED");
            instanceRepository.save(staleInstance);
            service.setHostIp("127.0.0.1");
            service.setHost("localhost");
            service.setPort(port);
            service.setPid(0);
            service.setRuntimeType("LOCAL_JVM");
            service.setContainerName(null);
            service.setRestartCommand(null);
            service.setRestartWebhookUrl(null);
            service.setHealthUrl(localHealthUrl);
            service.setLogsUrl(baseUrl + "/pulseops/logs");
            service.setWorkingDir(null);
            service.setLaunchCommand(null);
            service.setStatus("UP");
            service.setLastHeartbeat(Instant.now());
            service.setActiveInstanceId(instanceId);
            registeredServiceRepository.save(service);
            log.info("Promoted live LOCAL_JVM instance {} for service {} and retired stale {}",
                    instanceId, service.getServiceName(), staleInstance.getInstanceId());
            return true;
        } catch (Exception exception) {
            log.debug("Local instance fallback failed for service '{}': {}",
                    service.getServiceName(), exception.getMessage());
            return false;
        }
    }
}
