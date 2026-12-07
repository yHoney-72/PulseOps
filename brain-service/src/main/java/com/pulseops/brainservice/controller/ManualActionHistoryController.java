package com.pulseops.brainservice.controller;

import com.pulseops.brainservice.dto.ManualActionHistoryView;
import com.pulseops.brainservice.service.ManualActionHistoryService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/action-history")
public class ManualActionHistoryController {

    private final ManualActionHistoryService historyService;

    public ManualActionHistoryController(ManualActionHistoryService historyService) {
        this.historyService = historyService;
    }

    @GetMapping
    public ResponseEntity<List<ManualActionHistoryView>> latest(
            @RequestParam(required = false) String target,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int limit) {
        if (page < 0 || limit < 1 || limit > 1000) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(historyService.latest(blankToNull(target), page, limit));
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
