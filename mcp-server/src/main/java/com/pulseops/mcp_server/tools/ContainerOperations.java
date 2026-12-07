package com.pulseops.mcp_server.tools;

import java.time.Duration;

public interface ContainerOperations {
    String recentLogs(String containerName, int lines, Duration timeout);

    String restart(String containerName, Duration timeout);
}
