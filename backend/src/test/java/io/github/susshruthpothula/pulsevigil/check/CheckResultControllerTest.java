package io.github.susshruthpothula.pulsevigil.check;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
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
@Import({SecurityConfig.class, TokenService.class})
class CheckResultControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private CheckResultService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    @Test
    void returnsLatestResults() throws Exception {
        when(service.latest(7L, 50)).thenReturn(List.of(
                new CheckResultResponse(Instant.parse("2026-11-21T12:01:00Z"), "eu-central", CheckStatus.UP, 120, 200, null),
                new CheckResultResponse(Instant.parse("2026-11-21T12:00:00Z"), "us-east", CheckStatus.DOWN, 5000, null,
                        "Timed out after 5000 ms")));

        mvc.perform(get("/api/monitors/7/results").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].checkedAt").value("2026-11-21T12:01:00Z"))
                .andExpect(jsonPath("$[0].region").value("eu-central"))
                .andExpect(jsonPath("$[0].status").value("UP"))
                .andExpect(jsonPath("$[0].statusCode").value(200))
                .andExpect(jsonPath("$[1].region").value("us-east"))
                .andExpect(jsonPath("$[1].status").value("DOWN"))
                .andExpect(jsonPath("$[1].error").value("Timed out after 5000 ms"));
    }

    @Test
    void passesTheLimitThrough() throws Exception {
        when(service.latest(7L, 5)).thenReturn(List.of());

        mvc.perform(get("/api/monitors/7/results").param("limit", "5").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk());

        verify(service).latest(7L, 5);
    }

    @Test
    void unknownMonitorIs404() throws Exception {
        when(service.latest(99L, 50)).thenThrow(new NotFoundException("Monitor 99 not found"));

        mvc.perform(get("/api/monitors/99/results").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Monitor 99 not found"));
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/monitors/7/results"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void adminCanReadResults() throws Exception {
        when(service.latest(7L, 50)).thenReturn(List.of());

        mvc.perform(get("/api/monitors/7/results").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk());
    }

    @Test
    void viewerCannotWriteToResults() throws Exception {
        mvc.perform(post("/api/monitors/7/results").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void rangeReturnsAPageWithItsCursor() throws Exception {
        Instant from = Instant.parse("2026-11-21T12:00:00Z");
        Instant to = Instant.parse("2026-11-21T13:00:00Z");
        when(service.range(7L, from, to, null)).thenReturn(new ResultRangeResponse(from, to, List.of(
                new CheckResultResponse(from.plusSeconds(5), "eu-central", CheckStatus.UP, 120, 200, null)), "abc"));

        mvc.perform(get("/api/monitors/7/results/range").param("from", "2026-11-21T12:00:00Z")
                        .param("to", "2026-11-21T13:00:00Z").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-11-21T12:00:00Z"))
                .andExpect(jsonPath("$.to").value("2026-11-21T13:00:00Z"))
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].region").value("eu-central"))
                .andExpect(jsonPath("$.nextCursor").value("abc"));
    }

    @Test
    void rangePassesTheCursorThrough() throws Exception {
        Instant from = Instant.parse("2026-11-21T12:00:00Z");
        Instant to = Instant.parse("2026-11-21T13:00:00Z");
        when(service.range(7L, from, to, "abc")).thenReturn(new ResultRangeResponse(from, to, List.of(), null));

        mvc.perform(get("/api/monitors/7/results/range").param("from", "2026-11-21T12:00:00Z")
                        .param("to", "2026-11-21T13:00:00Z").param("cursor", "abc")
                        .header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextCursor").doesNotExist());

        verify(service).range(7L, from, to, "abc");
    }

    @Test
    void rangeNeedsFromAndToAsTimes() throws Exception {
        mvc.perform(get("/api/monitors/7/results/range").param("to", "2026-11-21T13:00:00Z")
                        .header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/monitors/7/results/range").param("from", "yesterday")
                        .param("to", "2026-11-21T13:00:00Z").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void rangeProblemsFromTheServiceAre400() throws Exception {
        when(service.range(eq(7L), any(),
                any(), any()))
                .thenThrow(new BadRequestException("from must be before to"));

        mvc.perform(get("/api/monitors/7/results/range").param("from", "2026-11-21T13:00:00Z")
                        .param("to", "2026-11-21T12:00:00Z").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("from must be before to"));
    }

    @Test
    void rangeNeedsAToken() throws Exception {
        mvc.perform(get("/api/monitors/7/results/range").param("from", "2026-11-21T12:00:00Z")
                        .param("to", "2026-11-21T13:00:00Z"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
