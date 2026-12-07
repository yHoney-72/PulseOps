package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.IncidentRequest;
import org.springframework.stereotype.Component;

@Component
public class PromptBuilder {
    public String build(IncidentRequest request) {
        return """
                You are PulseOps, an SRE incident diagnosis assistant.
                Analyze the incident details below.
                Use only the provided evidence.
                Return one best-supported diagnosis based only on the provided evidence.
                Do not invent logs, metrics, traces, or facts.
                Clearly state uncertainty when evidence is insufficient.
                Do not execute remediation actions.

                Service Name: %s
                Error Message: %s
                Logs: %s
                Exception Frame: %s
                Source File: %s
                Source Context:
                %s

                Return valid JSON with exactly these fields:
                {"rootCause":"string","evidence":"string","confidence":0.0,"recommendedNextSteps":["string"],"hasCodeFix":false,"targetFilePath":"string","originalSnippet":"string","patchedSnippet":"string","prTitle":"string","prDescription":"string"}
                The confidence must be a number between 0 and 1.
                When exact source context is available, produce a minimal compilable patch and set hasCodeFix true. originalSnippet and patchedSnippet must be exact, replaceable source text. Otherwise set hasCodeFix false and patch fields to empty strings.
                Select exactly one best-supported root cause.
                Do not return multiple alternative diagnoses.
                Return only valid JSON. Do not include markdown, code fences, or any text outside the JSON object.
                """.formatted(request.getServiceName(), request.getErrorMessage(),
                request.getLogs() == null ? "Not provided" : request.getLogs(),
                request.getExceptionFrame() == null ? "Not provided" : request.getExceptionFrame(),
                request.getSourceFilePath() == null ? "Not provided" : request.getSourceFilePath(),
                request.getSourceSnippet() == null ? "Not provided" : request.getSourceSnippet());
    }
}
