package com.pulseops.brainservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.List;
import com.pulseops.brainservice.dto.ServiceInstanceSummary;
import com.pulseops.brainservice.util.DatabaseText;

@Entity
@Table(name = "registered_services")
public class RegisteredServiceEntity {

    @Id
    @Column(name = "service_name", nullable = false, unique = true)
    private String serviceName;

    @Column(name = "host_ip", nullable = false)
    private String hostIp;

    @Column(name = "host_name")
    private String host;

    @Column(nullable = false)
    private int port;

    @Column(nullable = false)
    private long pid;

    @Column(name = "runtime_type", nullable = false)
    private String runtimeType;

    @Column(name = "java_version")
    private String javaVersion;

    @Column(name = "java_vendor")
    private String javaVendor;

    @Column(name = "container_name")
    private String containerName;

    @Column(name = "restart_command", columnDefinition = "TEXT")
    private String restartCommand;

    @Column(name = "restart_webhook_url", columnDefinition = "TEXT")
    private String restartWebhookUrl;

    @Column(name = "health_url", nullable = false, columnDefinition = "TEXT")
    private String healthUrl;

    @Column(name = "logs_url", nullable = false, columnDefinition = "TEXT")
    private String logsUrl;

    @Column(name = "working_dir", columnDefinition = "TEXT")
    private String workingDir;

    @Column(name = "launch_command", columnDefinition = "TEXT")
    private String launchCommand;

    @Column(nullable = false)
    private String status;

    @Column(name = "auto_heal_enabled", nullable = false)
    private boolean autoHealEnabled = true;

    @Column(name = "approval_required", nullable = false)
    private boolean approvalRequired = false;

    @Column(name = "last_heartbeat", nullable = false)
    private Instant lastHeartbeat;

    @Column(name = "active_instance_id")
    private String activeInstanceId;

    @Transient
    private List<ServiceInstanceSummary> instances = List.of();

    @Column(name = "heap_used_mb")
    private long heapUsedMb;

    @Column(name = "heap_max_mb")
    private long heapMaxMb;

    @Column(name = "active_threads")
    private int activeThreads;

    public RegisteredServiceEntity() {}

    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) {
        this.serviceName = DatabaseText.limit(serviceName, DatabaseText.VARCHAR_LIMIT);
    }
    public String getHostIp() { return hostIp; }
    public void setHostIp(String hostIp) {
        this.hostIp = DatabaseText.limit(hostIp, DatabaseText.VARCHAR_LIMIT);
    }
    public String getHost() { return host; }
    public void setHost(String host) {
        this.host = DatabaseText.limit(host, DatabaseText.VARCHAR_LIMIT);
    }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public long getPid() { return pid; }
    public void setPid(long pid) { this.pid = pid; }
    public String getRuntimeType() { return runtimeType; }
    public void setRuntimeType(String runtimeType) {
        this.runtimeType = DatabaseText.limit(runtimeType, DatabaseText.VARCHAR_LIMIT);
    }
    public String getJavaVersion() { return javaVersion; }
    public void setJavaVersion(String javaVersion) {
        this.javaVersion = DatabaseText.limit(javaVersion, DatabaseText.VARCHAR_LIMIT);
    }
    public String getJavaVendor() { return javaVendor; }
    public void setJavaVendor(String javaVendor) {
        this.javaVendor = DatabaseText.limit(javaVendor, DatabaseText.VARCHAR_LIMIT);
    }
    public String getContainerName() { return containerName; }
    public void setContainerName(String containerName) {
        this.containerName = DatabaseText.limit(containerName, DatabaseText.VARCHAR_LIMIT);
    }
    public String getRestartCommand() { return restartCommand; }
    public void setRestartCommand(String restartCommand) {
        this.restartCommand = DatabaseText.limit(restartCommand, DatabaseText.TEXT_LIMIT);
    }
    public String getRestartWebhookUrl() { return restartWebhookUrl; }
    public void setRestartWebhookUrl(String restartWebhookUrl) {
        this.restartWebhookUrl = DatabaseText.limit(restartWebhookUrl, DatabaseText.TEXT_LIMIT);
    }
    public String getHealthUrl() { return healthUrl; }
    public void setHealthUrl(String healthUrl) {
        this.healthUrl = DatabaseText.limit(healthUrl, DatabaseText.TEXT_LIMIT);
    }
    public String getLogsUrl() { return logsUrl; }
    public void setLogsUrl(String logsUrl) {
        this.logsUrl = DatabaseText.limit(logsUrl, DatabaseText.TEXT_LIMIT);
    }
    public String getWorkingDir() { return workingDir; }
    public void setWorkingDir(String workingDir) {
        this.workingDir = DatabaseText.limit(workingDir, DatabaseText.TEXT_LIMIT);
    }
    public String getLaunchCommand() { return launchCommand; }
    public void setLaunchCommand(String launchCommand) {
        this.launchCommand = DatabaseText.limit(launchCommand, DatabaseText.TEXT_LIMIT);
    }
    public String getStatus() { return status; }
    public void setStatus(String status) {
        this.status = DatabaseText.limit(status, DatabaseText.VARCHAR_LIMIT);
    }
    public boolean isAutoHealEnabled() { return autoHealEnabled; }
    public void setAutoHealEnabled(boolean autoHealEnabled) { this.autoHealEnabled = autoHealEnabled; }
    public boolean isApprovalRequired() { return approvalRequired; }
    public void setApprovalRequired(boolean approvalRequired) { this.approvalRequired = approvalRequired; }

    public Instant getLastHeartbeat() { return lastHeartbeat; }
    public void setLastHeartbeat(Instant lastHeartbeat) { this.lastHeartbeat = lastHeartbeat; }
    public String getActiveInstanceId() { return activeInstanceId; }
    public void setActiveInstanceId(String activeInstanceId) {
        this.activeInstanceId = DatabaseText.limit(activeInstanceId, DatabaseText.VARCHAR_LIMIT);
    }
    public List<ServiceInstanceSummary> getInstances() { return instances; }
    public void setInstances(List<ServiceInstanceSummary> instances) {
        this.instances = instances == null ? List.of() : List.copyOf(instances);
    }
    public long getHeapUsedMb() { return heapUsedMb; }
    public void setHeapUsedMb(long heapUsedMb) { this.heapUsedMb = heapUsedMb; }
    public long getHeapMaxMb() { return heapMaxMb; }
    public void setHeapMaxMb(long heapMaxMb) { this.heapMaxMb = heapMaxMb; }
    public int getActiveThreads() { return activeThreads; }
    public void setActiveThreads(int activeThreads) { this.activeThreads = activeThreads; }
}
