package io.github.susshruthpothula.pulsevigil.check;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CheckResultController.class)
@Import(SecurityConfig.class)
class CheckResultControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private CheckResultService service;

    @Test
    void returnsLatestResults() throws Exception {
        when(service.latest(7L, 50)).thenReturn(List.of(
                new CheckResultResponse(Instant.parse("2026-11-21T12:01:00Z"), CheckStatus.UP, 120, 200, null),
                new CheckResultResponse(Instant.parse("2026-11-21T12:00:00Z"), CheckStatus.DOWN, 5000, null,
                        "Timed out after 5000 ms")));

        mvc.perform(get("/api/monitors/7/results"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].checkedAt").value("2026-11-21T12:01:00Z"))
                .andExpect(jsonPath("$[0].status").value("UP"))
                .andExpect(jsonPath("$[0].statusCode").value(200))
                .andExpect(jsonPath("$[1].status").value("DOWN"))
                .andExpect(jsonPath("$[1].error").value("Timed out after 5000 ms"));
    }

    @Test
    void passesTheLimitThrough() throws Exception {
        when(service.latest(7L, 5)).thenReturn(List.of());

        mvc.perform(get("/api/monitors/7/results").param("limit", "5"))
                .andExpect(status().isOk());

        verify(service).latest(7L, 5);
    }

    @Test
    void unknownMonitorIs404() throws Exception {
        when(service.latest(99L, 50)).thenThrow(new NotFoundException("Monitor 99 not found"));

        mvc.perform(get("/api/monitors/99/results"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Monitor 99 not found"));
    }
}
