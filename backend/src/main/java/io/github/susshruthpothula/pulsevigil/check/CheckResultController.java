package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.common.Guests;
import java.time.Instant;
import java.util.List;
import org.springframework.security.core.Authentication;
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
                                            @RequestParam(defaultValue = "" + CheckResultService.DEFAULT_LIMIT) int limit,
                                            Authentication authentication) {
        List<CheckResultResponse> found = service.latest(monitorId, limit);
        return Guests.isGuest(authentication) ? found.stream().map(CheckResultResponse::forGuest).toList() : found;
    }

    @GetMapping("/api/monitors/{monitorId}/results/range")
    public ResultRangeResponse range(@PathVariable long monitorId, @RequestParam Instant from, @RequestParam Instant to,
                                     @RequestParam(required = false) String cursor, Authentication authentication) {
        ResultRangeResponse found = service.range(monitorId, from, to, cursor);
        return Guests.isGuest(authentication) ? found.forGuest() : found;
    }
}
