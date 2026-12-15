package io.github.susshruthpothula.pulsevigil.quorum.live;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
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
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.quorum.QuorumDecision.Verdict;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.IncidentRef;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorum;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.MonitorQuorumResponse;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.QuorumPage;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.RegionVote;
import io.github.susshruthpothula.pulsevigil.quorum.live.QuorumResponses.VoteState;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(QuorumController.class)
@Import({SecurityConfig.class, TokenService.class})
class QuorumControllerTest {

    private static final Instant AT = Instant.parse("2026-12-15T14:06:00Z");
    private static final List<String> REGIONS = List.of("eu-central", "us-east", "ap-south");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private QuorumService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    @Test
    void returnsOneMonitorWithItsVotesAndSituation() throws Exception {
        when(service.forMonitor(eq(7L), any())).thenReturn(new MonitorQuorumResponse(AT, REGIONS, 10_000, down()));

        mvc.perform(get("/api/monitors/7/quorum").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evaluatedAt").value("2026-12-15T14:06:00Z"))
                .andExpect(jsonPath("$.regions.length()").value(3))
                .andExpect(jsonPath("$.evaluationIntervalMs").value(10_000))
                .andExpect(jsonPath("$.monitor.verdict").value("DOWN"))
                .andExpect(jsonPath("$.monitor.downRegions").value(2))
                .andExpect(jsonPath("$.monitor.requiredRegions").value(2))
                .andExpect(jsonPath("$.monitor.situation").value("INCIDENT_OPEN"))
                .andExpect(jsonPath("$.monitor.incident.id").value(31))
                .andExpect(jsonPath("$.monitor.incident.open").value(true))
                .andExpect(jsonPath("$.monitor.votes[0].region").value("eu-central"))
                .andExpect(jsonPath("$.monitor.votes[0].state").value("DOWN"))
                .andExpect(jsonPath("$.monitor.votes[0].statusCode").value(503))
                .andExpect(jsonPath("$.monitor.votes[2].state").value("NO_DATA"))
                .andExpect(jsonPath("$.monitor.votes[2].checkedAt").doesNotExist());
    }

    @Test
    void pagePassesAfterAndLimitThrough() throws Exception {
        when(service.page(eq(40L), eq(20), any())).thenReturn(new QuorumPage(AT, REGIONS, 10_000, List.of(down()), 41L));

        mvc.perform(get("/api/quorum").param("after", "40").param("limit", "20")
                        .header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monitors.length()").value(1))
                .andExpect(jsonPath("$.nextAfter").value(41));

        verify(service).page(eq(40L), eq(20), any());
    }

    @Test
    void pageStartsAtTheBeginningByDefault() throws Exception {
        when(service.page(anyLong(), anyInt(), any())).thenReturn(new QuorumPage(AT, REGIONS, 10_000, List.of(), null));

        mvc.perform(get("/api/quorum").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextAfter").doesNotExist());

        verify(service).page(eq(0L), eq(QuorumService.DEFAULT_LIMIT), any());
    }

    @Test
    void unknownMonitorIs404() throws Exception {
        when(service.forMonitor(eq(99L), any())).thenThrow(new NotFoundException("Monitor 99 not found"));

        mvc.perform(get("/api/monitors/99/quorum").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Monitor 99 not found"));
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/quorum")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/monitors/7/quorum")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void viewerCannotPost() throws Exception {
        mvc.perform(post("/api/quorum").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    private static MonitorQuorum down() {
        return new MonitorQuorum(7, 65_000, Verdict.DOWN, 0, 2, 2, List.of(
                new RegionVote("eu-central", VoteState.DOWN, AT.minusSeconds(2), CheckStatus.DOWN, 41, 503, "HTTP 503"),
                new RegionVote("us-east", VoteState.DOWN, AT.minusSeconds(1), CheckStatus.DOWN, 38, 503, "HTTP 503"),
                RegionVote.noData("ap-south")),
                QuorumSituation.INCIDENT_OPEN, new IncidentRef(31, AT.minusSeconds(210), null, true), false, null);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
