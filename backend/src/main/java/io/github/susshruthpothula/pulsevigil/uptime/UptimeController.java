package io.github.susshruthpothula.pulsevigil.uptime;

import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.AllMonitors;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorUptime;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

// Read only, so viewers can use it too (the GET rule in SecurityConfig).
@RestController
public class UptimeController {

    private final UptimeService service;

    public UptimeController(UptimeService service) {
        this.service = service;
    }

    /** Uptime over 24h, 7d, 30d and 90d, per region over 24h, and the SLO. */
    @GetMapping("/api/monitors/{monitorId}/uptime")
    public MonitorUptime forMonitor(@PathVariable long monitorId) {
        return service.forMonitor(monitorId, Instant.now());
    }

    /** Every monitor's uptime over one window: 24h (default), 7d, 30d or 90d. */
    @GetMapping("/api/uptime")
    public AllMonitors forAll(@RequestParam(defaultValue = "24h") String window) {
        UptimeWindow parsed = UptimeWindow.fromLabel(window).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.BAD_REQUEST, "window must be 24h, 7d, 30d or 90d"));
        return service.forAll(parsed, Instant.now());
    }
}
