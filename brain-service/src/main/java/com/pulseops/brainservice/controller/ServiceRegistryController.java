package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.ServiceInstanceSummary;
import com.pulseops.brainservice.engine.IncidentDetector;
import com.pulseops.brainservice.entity.RegisteredServiceEntity;
import com.pulseops.brainservice.entity.RegisteredServiceInstanceEntity;
import com.pulseops.brainservice.repository.RegisteredServiceInstanceRepository;
import com.pulseops.brainservice.repository.RegisteredServiceRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/registry")
public class ServiceRegistryController {

    private final RegisteredServiceRepository repository;
    private final RegisteredServiceInstanceRepository instanceRepository;
    private final HttpClient httpClient;
    private static final int MAX_LOG_RESPONSE_BYTES = 256 * 1024;
    private static final Duration INSTANCE_TTL = Duration.ofSeconds(30);

    @Autowired(required = false)
    private IncidentDetector incidentDetector;

    @Value("${pulseops.security.api-key:}")
    private String apiKey = "";

    @Value("${pulseops.remediation.allowed-webhook-hosts:}")
    private String allowedWebhookHosts = "";

    @Autowired
    public ServiceRegistryController(
            RegisteredServiceRepository repository,
            RegisteredServiceInstanceRepository instanceRepository) {
        this.repository = repository;
        this.instanceRepository = instanceRepository;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(Redirect.NEVER)
                .build();
    }

    public ServiceRegistryController(RegisteredServiceRepository repository) {
        this(repository, null);
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(
            @Valid @RequestBody RegistrationRequest request,
            @RequestHeader(name = "X-PulseOps-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorizedResponse();
        }
        if (request == null) {
            return ResponseEntity.badRequest().build();
        }
        if (request.port() < 1 || request.port() > 65535
                || !isRegisteredEndpoint(request.healthUrl(), request.hostIp(), request.port())
                || !isRegisteredEndpoint(request.logsUrl(), request.hostIp(), request.port())
                || !sameOrigin(URI.create(request.healthUrl()), URI.create(request.logsUrl()))
                || (hasText(request.restartWebhookUrl())
                && !isAllowedWebhook(request.restartWebhookUrl()))) {
            return ResponseEntity.badRequest().build();
        }
        Instant now = Instant.now();
        List<RegisteredServiceInstanceEntity> sameEndpoint = instanceRepository == null
                ? List.of()
                : instanceRepository
                        .findAllByServiceNameAndHostIpAndPortOrderByLastHeartbeatAtDesc(
                                request.serviceName(), request.hostIp(), request.port());
        RegisteredServiceInstanceEntity instance = sameEndpoint.isEmpty()
                ? instanceRepository == null
                        ? null
                        : instanceRepository.findById(createInstanceId(request))
                                .orElseGet(RegisteredServiceInstanceEntity::new)
                : sameEndpoint.get(0);
        String instanceId = instance == null || instance.getInstanceId() == null
                ? createInstanceId(request) : instance.getInstanceId();

        if (instance != null) {
            copyRegistration(request, instanceId, now, instance);
            instanceRepository.save(instance);
            if (sameEndpoint.size() > 1) {
                instanceRepository.deleteAll(sameEndpoint.subList(1, sameEndpoint.size()));
            }
        }

        RegisteredServiceEntity service = repository.findById(request.serviceName())
                .orElseGet(RegisteredServiceEntity::new);

        copyRegistration(request, instanceId, now, service);
        repository.save(service);
        return ResponseEntity.ok(Map.of("instanceId", instanceId));
    }

    @PostMapping("/deregister")
    public ResponseEntity<?> deregister(
            @RequestBody DeregistrationRequest request,
            @RequestHeader(name = "X-PulseOps-Key", required = false) String requestApiKey) {
        if (!isAuthorized(requestApiKey)) {
            return unauthorizedResponse();
        }
        if (request.serviceName() == null || request.serviceName().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        String instanceId = request.instanceId() == null || request.instanceId().isBlank()
                ? null : request.instanceId().trim();
        if (instanceId == null) {
            return ResponseEntity.badRequest().build();
        }

        int[] stoppedPort = new int[1];
        if (instanceRepository != null) {
            instanceRepository.findById(instanceId).ifPresent(instance -> {
                if (Objects.equals(instance.getServiceName(), request.serviceName())) {
                    stoppedPort[0] = instance.getPort();
                    instance.setStatus("STOPPED");
                    instanceRepository.save(instance);
                }
            });
        }

        if (incidentDetector != null) {
            incidentDetector.clearInstanceFailures(request.serviceName(), instanceId);
        }

        repository.findById(request.serviceName()).ifPresent(service -> {
            if (instanceRepository != null) {
                Instant cutoff = Instant.now().minus(INSTANCE_TTL);
                for (RegisteredServiceInstanceEntity sibling : instanceRepository
                        .findAllByServiceNameOrderByLastHeartbeatAtDesc(request.serviceName())) {
                    if (Objects.equals(instanceId, sibling.getInstanceId())
                            || "STOPPED".equalsIgnoreCase(sibling.getStatus())) {
                        continue;
                    }
                    boolean expired = !isLive(sibling, cutoff);
                    boolean samePortSyntheticLocal = "LOCAL_JVM".equalsIgnoreCase(sibling.getRuntimeType())
                            && sibling.getPid() == 0
                            && (stoppedPort[0] <= 0 || sibling.getPort() == stoppedPort[0]);
                    if (expired || samePortSyntheticLocal) {
                        sibling.setStatus("STOPPED");
                        instanceRepository.save(sibling);
                        if (incidentDetector != null) {
                            incidentDetector.clearInstanceFailures(
                                    request.serviceName(), sibling.getInstanceId());
                        }
                    }
                }
            }
            RegisteredServiceInstanceEntity next = latestLiveInstance(request.serviceName());
            if (next == null) {
                service.setStatus("STOPPED");
                service.setActiveInstanceId(null);
                repository.save(service);
            } else if (instanceId.equals(service.getActiveInstanceId())) {
                copyInstance(next, service);
                repository.save(service);
            }
        });
        return ResponseEntity.ok().build();
    }

    @GetMapping({"", "/services"})
    public List<RegisteredServiceEntity> services() {
        Instant cutoff = Instant.now().minus(INSTANCE_TTL);
        List<RegisteredServiceEntity> services = repository.findAll();
        List<RegisteredServiceEntity> response = new ArrayList<>(services.size());
        for (RegisteredServiceEntity service : services) {
            List<RegisteredServiceInstanceEntity> live = instanceRepository == null
                    ? List.of()
                    : instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(
                                    service.getServiceName()).stream()
                            .filter(instance -> isLive(instance, cutoff))
                            .toList();
            RegisteredServiceEntity safeService = publicView(service);
            safeService.setInstances(live.stream()
                    .map(instance -> toSummary(instance,
                            instance.getInstanceId().equals(service.getActiveInstanceId())))
                    .toList());
            response.add(safeService);
        }
        return response;
    }

    @PatchMapping("/services/{serviceName}/policy")
    public ResponseEntity<RegisteredServiceEntity> policy(
            @PathVariable String serviceName,
            @RequestBody PolicyRequest request) {
        return repository.findById(serviceName)
                .map(service -> {
                    if (request.autoHealEnabled() != null) {
                        service.setAutoHealEnabled(request.autoHealEnabled());
                    }
                    if (request.approvalRequired() != null) {
                        service.setApprovalRequired(request.approvalRequired());
                    }
                    RegisteredServiceEntity saved = repository.save(service);
                    return ResponseEntity.ok(publicView(saved));
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    private RegisteredServiceEntity publicView(RegisteredServiceEntity service) {
        RegisteredServiceEntity view = new RegisteredServiceEntity();
        view.setServiceName(service.getServiceName());
        view.setHostIp(service.getHostIp());
        view.setHost(service.getHost());
        view.setPort(service.getPort());
        view.setPid(service.getPid());
        view.setRuntimeType(service.getRuntimeType());
        view.setJavaVersion(service.getJavaVersion());
        view.setJavaVendor(service.getJavaVendor());
        view.setContainerName(service.getContainerName());
        view.setRestartCommand(service.getRestartCommand());
        view.setRestartWebhookUrl(service.getRestartWebhookUrl());
        view.setHealthUrl(service.getHealthUrl());
        view.setLogsUrl(service.getLogsUrl());
        view.setWorkingDir(service.getWorkingDir());
        view.setLaunchCommand(service.getLaunchCommand());
        view.setStatus(service.getStatus());
        view.setAutoHealEnabled(service.isAutoHealEnabled());
        view.setApprovalRequired(service.isApprovalRequired());
        view.setLastHeartbeat(service.getLastHeartbeat());
        view.setActiveInstanceId(service.getActiveInstanceId());
        view.setInstances(service.getInstances());
        view.setHeapUsedMb(service.getHeapUsedMb());
        view.setHeapMaxMb(service.getHeapMaxMb());
        view.setActiveThreads(service.getActiveThreads());
        redactInternalConfiguration(view);
        return view;
    }

    @GetMapping("/services/{serviceName}/logs")
    public ResponseEntity<String> logs(@PathVariable String serviceName) {
        return repository.findById(serviceName)
                .map(service -> {
                    if (service.getLogsUrl() == null || service.getLogsUrl().isBlank()) {
                        return ResponseEntity.status(502).body("Logs endpoint is not configured");
                    }
                    try {
                        URI uri = URI.create(service.getLogsUrl());
                        URI healthUri = URI.create(service.getHealthUrl());
                        if (!sameOrigin(uri, healthUri)) {
                            return ResponseEntity.status(502).body("Logs endpoint is unavailable");
                        }
                        if (uri.getQuery() == null) {
                            uri = URI.create(service.getLogsUrl() + "?lines=100");
                        } else {
                            uri = URI.create(service.getLogsUrl() + "&lines=100");
                        }
                        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(uri)
                                .timeout(Duration.ofSeconds(5))
                                .GET();
                        if (apiKey != null && !apiKey.isBlank()) {
                            requestBuilder.header("X-PulseOps-Key", apiKey);
                        }
                        HttpResponse<java.io.InputStream> response = httpClient.send(
                                requestBuilder.build(), HttpResponse.BodyHandlers.ofInputStream());
                        if (response.statusCode() >= 200 && response.statusCode() < 300) {
                            try (java.io.InputStream body = response.body()) {
                                byte[] bytes = body.readNBytes(MAX_LOG_RESPONSE_BYTES + 1);
                                if (bytes.length > MAX_LOG_RESPONSE_BYTES) {
                                    return ResponseEntity.status(502)
                                            .body("Logs response exceeds the allowed size");
                                }
                                return ResponseEntity.ok(
                                        new String(bytes, StandardCharsets.UTF_8));
                            }
                        }
                        response.body().close();
                        return ResponseEntity.status(502).body(
                                "Logs endpoint returned HTTP " + response.statusCode());
                    } catch (Exception exception) {
                        return ResponseEntity.status(502).body("Logs endpoint unavailable");
                    }
                })
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    public record RegistrationRequest(
            @NotBlank(message = "serviceName is required")
            @Size(max = 255, message = "serviceName must be at most 255 characters")
            String serviceName,
            @NotBlank(message = "hostIp is required")
            @Size(max = 255, message = "hostIp must be at most 255 characters")
            String hostIp,
            @Min(value = 1, message = "port must be between 1 and 65535")
            @Max(value = 65535, message = "port must be between 1 and 65535")
            int port,
            long pid,
            @NotBlank(message = "runtimeType is required")
            @Size(max = 255, message = "runtimeType must be at most 255 characters")
            String runtimeType,
            @NotBlank(message = "healthUrl is required")
            String healthUrl,
            @NotBlank(message = "logsUrl is required")
            String logsUrl,
            String workingDir,
            String launchCommand,
            String host,
            String containerName,
            String restartCommand,
            String restartWebhookUrl,
            String instanceId,
            String javaVersion,
            String javaVendor) {
        public RegistrationRequest(
                String serviceName,
                String hostIp,
                int port,
                long pid,
                String runtimeType,
                String healthUrl,
                String logsUrl,
                String workingDir,
                String launchCommand,
                String host,
                String containerName,
                String restartCommand,
                String restartWebhookUrl,
                String instanceId) {
            this(serviceName, hostIp, port, pid, runtimeType, healthUrl, logsUrl, workingDir,
                    launchCommand, host, containerName, restartCommand, restartWebhookUrl,
                    instanceId, null, null);
        }
    }

    public record DeregistrationRequest(String serviceName, String instanceId) {
    }

    public record PolicyRequest(Boolean autoHealEnabled, Boolean approvalRequired) {
    }

    private boolean isRegisteredEndpoint(String value, String hostIp, int port) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            return ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && hostIp != null
                    && !hostIp.isBlank()
                    && uri.getHost() != null
                    && uri.getHost().equalsIgnoreCase(hostIp)
                    && effectivePort(uri) == port
                    && uri.getRawUserInfo() == null;
        } catch (Exception exception) {
            return false;
        }
    }

    private boolean isAllowedWebhook(String value) {
        if (allowedWebhookHosts == null || allowedWebhookHosts.isBlank() || !hasText(value)) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    && java.util.Arrays.stream(allowedWebhookHosts.split(","))
                            .map(String::trim)
                            .filter(host -> !host.isEmpty())
                            .anyMatch(host -> host.equalsIgnoreCase(uri.getHost()));
        } catch (Exception exception) {
            return false;
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private boolean isAuthorized(String requestApiKey) {
        return apiKey != null && !apiKey.isBlank()
                && MessageDigest.isEqual(
                        apiKey.getBytes(StandardCharsets.UTF_8),
                        (requestApiKey == null ? "" : requestApiKey)
                                .getBytes(StandardCharsets.UTF_8));
    }

    private ResponseEntity<String> unauthorizedResponse() {
        return ResponseEntity.status(401).body("Unauthorized");
    }

    private boolean sameOrigin(URI candidate, URI expected) {
        return candidate.getScheme() != null
                && candidate.getHost() != null
                && candidate.getRawUserInfo() == null
                && expected.getScheme() != null
                && expected.getHost() != null
                && candidate.getScheme().equalsIgnoreCase(expected.getScheme())
                && candidate.getHost().equalsIgnoreCase(expected.getHost())
                && effectivePort(candidate) == effectivePort(expected);
    }

    private int effectivePort(URI uri) {
        if (uri.getPort() >= 0) {
            return uri.getPort();
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private void redactInternalConfiguration(RegisteredServiceEntity service) {
        service.setRestartCommand(null);
        service.setRestartWebhookUrl(null);
        service.setLaunchCommand(null);
        service.setWorkingDir(null);
        service.setHealthUrl(null);
        service.setLogsUrl(null);
    }

    private String createInstanceId(RegistrationRequest request) {
        if (request.instanceId() != null && !request.instanceId().isBlank()) {
            return request.instanceId().trim();
        }
        String runtimeType = request.runtimeType() == null
                ? "UNKNOWN" : request.runtimeType().trim().toUpperCase(Locale.ROOT);
        String endpoint = blankToNull(request.containerName());
        if (endpoint == null) {
            endpoint = (request.host() == null || request.host().isBlank()
                    ? request.hostIp() : request.host().trim()) + ":" + request.port();
        }
        return runtimeType + ":" + endpoint;
    }

    private void copyRegistration(
            RegistrationRequest request,
            String instanceId,
            Instant now,
            RegisteredServiceInstanceEntity instance) {
        instance.setInstanceId(instanceId);
        instance.setServiceName(request.serviceName());
        instance.setHostIp(request.hostIp());
        instance.setHost(request.host() == null || request.host().isBlank()
                ? request.hostIp() : request.host().trim());
        instance.setPort(request.port());
        instance.setPid(request.pid());
        instance.setRuntimeType(request.runtimeType());
        instance.setJavaVersion(blankToNull(request.javaVersion()));
        instance.setJavaVendor(blankToNull(request.javaVendor()));
        instance.setContainerName(blankToNull(request.containerName()));
        instance.setRestartCommand(blankToNull(request.restartCommand()));
        instance.setRestartWebhookUrl(blankToNull(request.restartWebhookUrl()));
        instance.setHealthUrl(request.healthUrl());
        instance.setLogsUrl(request.logsUrl());
        instance.setWorkingDir(blankToNull(request.workingDir()));
        instance.setLaunchCommand(blankToNull(request.launchCommand()));
        instance.setStatus("UP");
        instance.setLastHeartbeatAt(now);
    }

    private void copyRegistration(
            RegistrationRequest request,
            String instanceId,
            Instant now,
            RegisteredServiceEntity service) {
        service.setServiceName(request.serviceName());
        service.setHostIp(request.hostIp());
        service.setHost(request.host() == null || request.host().isBlank()
                ? request.hostIp() : request.host().trim());
        service.setPort(request.port());
        service.setPid(request.pid());
        service.setRuntimeType(request.runtimeType());
        service.setJavaVersion(blankToNull(request.javaVersion()));
        service.setJavaVendor(blankToNull(request.javaVendor()));
        service.setContainerName(blankToNull(request.containerName()));
        service.setRestartCommand(blankToNull(request.restartCommand()));
        service.setRestartWebhookUrl(blankToNull(request.restartWebhookUrl()));
        service.setHealthUrl(request.healthUrl());
        service.setLogsUrl(request.logsUrl());
        if (request.workingDir() != null && !request.workingDir().isBlank()) {
            service.setWorkingDir(request.workingDir().trim());
        }
        if (request.launchCommand() != null && !request.launchCommand().isBlank()) {
            service.setLaunchCommand(request.launchCommand().trim());
        }
        service.setStatus("UP");
        service.setLastHeartbeat(now);
        service.setActiveInstanceId(instanceId);
    }

    private void copyInstance(
            RegisteredServiceInstanceEntity instance, RegisteredServiceEntity service) {
        service.setHostIp(instance.getHostIp());
        service.setHost(instance.getHost());
        service.setPort(instance.getPort());
        service.setPid(instance.getPid());
        service.setRuntimeType(instance.getRuntimeType());
        service.setJavaVersion(instance.getJavaVersion());
        service.setJavaVendor(instance.getJavaVendor());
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
    }

    private RegisteredServiceInstanceEntity latestLiveInstance(String serviceName) {
        if (instanceRepository == null) {
            return null;
        }
        Instant cutoff = Instant.now().minus(INSTANCE_TTL);
        return instanceRepository.findAllByServiceNameOrderByLastHeartbeatAtDesc(serviceName)
                .stream()
                .filter(instance -> isLive(instance, cutoff))
                .max(Comparator.comparing(RegisteredServiceInstanceEntity::getLastHeartbeatAt))
                .orElse(null);
    }

    private boolean isLive(RegisteredServiceInstanceEntity instance, Instant cutoff) {
        return !"STOPPED".equalsIgnoreCase(instance.getStatus())
                && instance.getLastHeartbeatAt() != null
                && !instance.getLastHeartbeatAt().isBefore(cutoff);
    }

    private ServiceInstanceSummary toSummary(
            RegisteredServiceInstanceEntity instance, boolean active) {
        return new ServiceInstanceSummary(
                instance.getInstanceId(),
                instance.getRuntimeType(),
                instance.getHost(),
                instance.getPort(),
                instance.getContainerName(),
                instance.getStatus(),
                instance.getLastHeartbeatAt(),
                active);
    }
}
