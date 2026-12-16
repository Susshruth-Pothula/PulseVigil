package io.github.susshruthpothula.pulsevigil.check;

import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CheckResultController {

    private final CheckResultService service;

    public CheckResultController(CheckResultService service) {
        this.service = service;
    }

    @GetMapping("/api/monitors/{monitorId}/results")
    public List<CheckResultResponse> latest(@PathVariable long monitorId,
                                            @RequestParam(defaultValue = "" + CheckResultService.DEFAULT_LIMIT) int limit) {
        return service.latest(monitorId, limit);
    }

    @GetMapping("/api/monitors/{monitorId}/results/range")
    public ResultRangeResponse range(@PathVariable long monitorId, @RequestParam Instant from, @RequestParam Instant to,
                                     @RequestParam(required = false) String cursor) {
        return service.range(monitorId, from, to, cursor);
    }
}
