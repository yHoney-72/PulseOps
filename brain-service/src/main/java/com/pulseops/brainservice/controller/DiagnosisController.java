package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import com.pulseops.brainservice.service.DiagnosisService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/diagnosis")
public class DiagnosisController {
    private final DiagnosisService diagnosisService;

    public DiagnosisController(DiagnosisService diagnosisService) {
        this.diagnosisService = diagnosisService;
    }
    @PostMapping("/stream")
    public DiagnosisResponse diagnoseStream(@Valid  @RequestBody IncidentRequest request) {
        return diagnosisService.diagnose(request);
    }
}
