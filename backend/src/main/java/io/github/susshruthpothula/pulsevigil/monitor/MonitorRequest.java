package io.github.susshruthpothula.pulsevigil.monitor;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MonitorRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull MonitorType type,
        @NotBlank @Size(max = 2048) String target,
        @Min(30) @Max(86400) Integer intervalSeconds,
        @Min(100) @Max(60000) Integer timeoutMs,
        @Min(100) @Max(599) Integer expectedStatus,
        Boolean enabled,
        Boolean onStatusPage
) {
    static final int DEFAULT_INTERVAL_SECONDS = 60;
    static final int DEFAULT_TIMEOUT_MS = 5000;

    int intervalOrDefault() {
        return intervalSeconds != null ? intervalSeconds : DEFAULT_INTERVAL_SECONDS;
    }

    int timeoutOrDefault() {
        return timeoutMs != null ? timeoutMs : DEFAULT_TIMEOUT_MS;
    }

    boolean enabledOrDefault() {
        return enabled == null || enabled;
    }
}
