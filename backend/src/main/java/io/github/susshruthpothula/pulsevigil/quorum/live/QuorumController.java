package io.github.susshruthpothula.pulsevigil.quorum.live;

import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorumResponse;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.QuorumPage;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class QuorumController {

    private final QuorumService service;

    public QuorumController(QuorumService service) {
        this.service = service;
    }

    @GetMapping("/api/quorum")
    public QuorumPage page(@RequestParam(defaultValue = "0") long after,
                           @RequestParam(defaultValue = "" + QuorumService.DEFAULT_LIMIT) int limit) {
        return service.page(after, limit, Instant.now());
    }

    @GetMapping("/api/monitors/{monitorId}/quorum")
    public MonitorQuorumResponse forMonitor(@PathVariable long monitorId) {
        return service.forMonitor(monitorId, Instant.now());
    }
}
