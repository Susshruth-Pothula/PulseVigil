package io.github.susshruthpothula.pulsevigil.check;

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

    /**
     * Latest results for one monitor, newest first. {@code limit} is kept between 1 and 500.
     */
    @GetMapping("/api/monitors/{monitorId}/results")
    public List<CheckResultResponse> latest(@PathVariable long monitorId,
                                            @RequestParam(defaultValue = "" + CheckResultService.DEFAULT_LIMIT) int limit) {
        return service.latest(monitorId, limit);
    }
}
