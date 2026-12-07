package com.pulseops.brainservice.dto;

import jakarta.validation.constraints.NotBlank;
import java.util.Map;

public class IncidentRequest {

    @NotBlank(message = "Service name is required")
    private String serviceName;

    @NotBlank(message = "Error message is required")
    private String errorMessage;

    private String logs;
    private String sourceSnippet;
    private String sourceFilePath;
    private Map<String, Object> exceptionFrame;

    public IncidentRequest() {
    }

    public String getServiceName() {
        return serviceName;
    }

    public void setServiceName(String serviceName) {
        this.serviceName = serviceName;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getLogs() {
        return logs;
    }

    public void setLogs(String logs) {
        this.logs = logs;
    }

    public String getSourceSnippet() { return sourceSnippet; }
    public void setSourceSnippet(String sourceSnippet) { this.sourceSnippet = sourceSnippet; }
    public String getSourceFilePath() { return sourceFilePath; }
    public void setSourceFilePath(String sourceFilePath) { this.sourceFilePath = sourceFilePath; }
    public Map<String, Object> getExceptionFrame() { return exceptionFrame; }
    public void setExceptionFrame(Map<String, Object> exceptionFrame) { this.exceptionFrame = exceptionFrame; }
}