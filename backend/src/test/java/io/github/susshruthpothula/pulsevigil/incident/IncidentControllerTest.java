package io.github.susshruthpothula.pulsevigil.incident;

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
import io.github.susshruthpothula.pulsevigil.check.CheckStatus;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.incident.IncidentService.StatusFilter;
import io.github.susshruthpothula.pulsevigil.quorum.VoteState;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(IncidentController.class)
@Import({SecurityConfig.class, TokenService.class})
class IncidentControllerTest {

    private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private IncidentService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    private final IncidentResponse open = new IncidentResponse(5L, 7L, "RTU website", true, START, null, 2, 2,
            "Connection refused", 1, START.plusSeconds(400), null, null);

    @Test
    void viewerCanListIncidents() throws Exception {
        when(service.list(StatusFilter.ALL, 50)).thenReturn(List.of(open));

        mvc.perform(get("/api/incidents").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(5))
                .andExpect(jsonPath("$[0].monitorName").value("RTU website"))
                .andExpect(jsonPath("$[0].open").value(true))
                .andExpect(jsonPath("$[0].reopenCount").value(1))
                .andExpect(jsonPath("$[0].startedAt").value("2026-11-30T12:00:00Z"));
    }

    @Test
    void statusAndLimitArePassedThrough() throws Exception {
        when(service.list(StatusFilter.OPEN, 10)).thenReturn(List.of());

        mvc.perform(get("/api/incidents").param("status", "open").param("limit", "10")
                        .header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk());

        verify(service).list(StatusFilter.OPEN, 10);
    }

    @Test
    void unknownStatusIs400() throws Exception {
        mvc.perform(get("/api/incidents").param("status", "sideways").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void monitorHistory() throws Exception {
        when(service.forMonitor(7L, 50)).thenReturn(List.of(open));

        mvc.perform(get("/api/monitors/7/incidents").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].monitorId").value(7));
    }

    @Test
    void historyOfUnknownMonitorIs404() throws Exception {
        when(service.forMonitor(99L, 50)).thenThrow(new NotFoundException("Monitor 99 not found"));

        mvc.perform(get("/api/monitors/99/incidents").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminAcknowledgesInTheirOwnName() throws Exception {
        IncidentResponse acknowledged = new IncidentResponse(5L, 7L, "RTU website", true, START, null, 2, 2,
                "Connection refused", 0, null, START.plusSeconds(30), "someone");
        when(service.acknowledge(eq(5L), eq("someone"), any())).thenReturn(acknowledged);

        mvc.perform(post("/api/incidents/5/acknowledge").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acknowledgedBy").value("someone"));

        verify(service).acknowledge(eq(5L), eq("someone"), any());
    }

    @Test
    void viewerCantAcknowledge() throws Exception {
        mvc.perform(post("/api/incidents/5/acknowledge").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void acknowledgingUnknownIncidentIs404() throws Exception {
        when(service.acknowledge(eq(99L), any(), any())).thenThrow(new NotFoundException("Incident 99 not found"));

        mvc.perform(post("/api/incidents/99/acknowledge").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isNotFound());
    }

    @Test
    void acknowledgingResolvedIncidentIs409() throws Exception {
        when(service.acknowledge(eq(5L), any(), any())).thenThrow(new ConflictException("Incident 5 is already resolved"));

        mvc.perform(post("/api/incidents/5/acknowledge").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Incident 5 is already resolved"));
    }

    @Test
    void changedAtTheSameTimeIs409() throws Exception {
        when(service.acknowledge(eq(5L), any(), any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(Incident.class.getName(), 5L));

        mvc.perform(post("/api/incidents/5/acknowledge").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isConflict());
    }

    @Test
    void viewerCanReadOneIncidentWithItsSteps() throws Exception {
        List<RecordedVote> votes = List.of(
                new RecordedVote("eu-central", VoteState.DOWN, START.minusSeconds(4), CheckStatus.DOWN, 503, 41,
                        "HTTP 503"),
                RecordedVote.noData("ap-south"));
        when(service.detail(5L)).thenReturn(new IncidentDetailResponse(open, List.of(
                new IncidentEventResponse(11L, IncidentEventKind.OPENED, START, 1, 2, 2, 125_000L, votes, null, false),
                new IncidentEventResponse(12L, IncidentEventKind.ACKNOWLEDGED, START.plusSeconds(30), null, null, null,
                        null, null, "admin", false)), 3, true, 1));

        mvc.perform(get("/api/incidents/5").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incident.id").value(5))
                .andExpect(jsonPath("$.incident.reopenCount").value(1))
                .andExpect(jsonPath("$.events.length()").value(2))
                .andExpect(jsonPath("$.events[0].kind").value("OPENED"))
                .andExpect(jsonPath("$.events[0].windowMs").value(125000))
                .andExpect(jsonPath("$.events[0].votes[0].state").value("DOWN"))
                .andExpect(jsonPath("$.events[0].votes[0].statusCode").value(503))
                .andExpect(jsonPath("$.events[0].votes[1].state").value("NO_DATA"))
                .andExpect(jsonPath("$.events[1].kind").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.events[1].actor").value("admin"))
                .andExpect(jsonPath("$.eventsOmitted").value(3))
                .andExpect(jsonPath("$.historyBackfilled").value(true))
                .andExpect(jsonPath("$.unrecordedReopens").value(1));
    }

    @Test
    void unknownIncidentIs404() throws Exception {
        when(service.detail(99L)).thenThrow(new NotFoundException("Incident 99 not found"));

        mvc.perform(get("/api/incidents/99").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Incident 99 not found"));
    }

    @Test
    void oneIncidentNeedsAToken() throws Exception {
        mvc.perform(get("/api/incidents/5")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
