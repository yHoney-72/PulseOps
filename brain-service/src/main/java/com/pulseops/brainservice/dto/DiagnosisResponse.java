package com.pulseops.brainservice.dto;

import java.util.List;

public class DiagnosisResponse {

    private String rootCause;
    private String evidence;
    private double confidence;
    private List<String> recommendedNextSteps;
    private boolean hasCodeFix;
    private String targetFilePath;
    private String originalSnippet;
    private String patchedSnippet;
    private String prTitle;
    private String prDescription;

    public DiagnosisResponse() {
    }

    public String getRootCause() {
        return rootCause;
    }

    public void setRootCause(String rootCause) {
        this.rootCause = rootCause;
    }

    public String getEvidence() {
        return evidence;
    }

    public void setEvidence(String evidence) {
        this.evidence = evidence;
    }

    public double getConfidence() {
        return confidence;
    }

    public void setConfidence(double confidence) {
        this.confidence = confidence;
    }

    public List<String> getRecommendedNextSteps() {
        return recommendedNextSteps;
    }

    public void setRecommendedNextSteps(
            List<String> recommendedNextSteps) {
        this.recommendedNextSteps = recommendedNextSteps;
    }

    public boolean isHasCodeFix() { return hasCodeFix; }
    public void setHasCodeFix(boolean hasCodeFix) { this.hasCodeFix = hasCodeFix; }
    public String getTargetFilePath() { return targetFilePath; }
    public void setTargetFilePath(String targetFilePath) { this.targetFilePath = targetFilePath; }
    public String getOriginalSnippet() { return originalSnippet; }
    public void setOriginalSnippet(String originalSnippet) { this.originalSnippet = originalSnippet; }
    public String getPatchedSnippet() { return patchedSnippet; }
    public void setPatchedSnippet(String patchedSnippet) { this.patchedSnippet = patchedSnippet; }
    public String getPrTitle() { return prTitle; }
    public void setPrTitle(String prTitle) { this.prTitle = prTitle; }
    public String getPrDescription() { return prDescription; }
    public void setPrDescription(String prDescription) { this.prDescription = prDescription; }
}