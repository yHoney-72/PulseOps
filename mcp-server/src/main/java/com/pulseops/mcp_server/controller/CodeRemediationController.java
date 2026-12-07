package com.pulseops.mcp_server.controller;

import com.pulseops.mcp_server.tools.CodeRemediationToolService;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/remediation")
public class CodeRemediationController {

    private final CodeRemediationToolService remediationTools;

    public CodeRemediationController(CodeRemediationToolService remediationTools) {
        this.remediationTools = remediationTools;
    }

    @GetMapping("/source")
    public Map<String, Object> source(@RequestParam String serviceName,
                                      @RequestParam String className,
                                      @RequestParam int lineNumber) {
        return remediationTools.readSourceByClass(serviceName, className, lineNumber);
    }

}
