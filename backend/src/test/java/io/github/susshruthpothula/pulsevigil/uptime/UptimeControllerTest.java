package io.github.susshruthpothula.pulsevigil.uptime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.AllMonitors;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MaintenanceExclusion;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorRow;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.MonitorUptime;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.Slo;
import io.github.susshruthpothula.pulsevigil.uptime.UptimeResponses.WindowUptime;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(UptimeController.class)
@Import({SecurityConfig.class, TokenService.class})
class UptimeControllerTest {

    private static final Instant FROM = Instant.parse("2026-12-04T12:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-05T12:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private UptimeService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    @Test
    void viewerCanReadAMonitorsUptime() throws Exception {
        when(service.forMonitor(eq(3L), any())).thenReturn(new MonitorUptime(3L,
                List.of(new WindowUptime("24h", FROM, TO, new BigDecimal("99.950"), 2000, 1999,
                        MaintenanceExclusion.EXACT, FROM)),
                List.of(),
                new Slo(new BigDecimal("99.9"), "30d", new BigDecimal("99.950"), true, new BigDecimal("0.5000"),
                        new BigDecimal("43.20"), new BigDecimal("21.60"))));

        mvc.perform(get("/api/monitors/3/uptime").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.windows[0].window").value("24h"))
                .andExpect(jsonPath("$.windows[0].uptime").value(99.95))
                .andExpect(jsonPath("$.windows[0].maintenanceExclusion").value("EXACT"))
                .andExpect(jsonPath("$.slo.met").value(true))
                .andExpect(jsonPath("$.slo.errorBudgetRemaining").value(0.5));
    }

    @Test
    void unknownMonitorIs404() throws Exception {
        when(service.forMonitor(eq(42L), any())).thenThrow(new NotFoundException("Monitor 42 not found"));

        mvc.perform(get("/api/monitors/42/uptime").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isNotFound());
    }

    @Test
    void listDefaultsToTheLastDay() throws Exception {
        when(service.forAll(eq(UptimeWindow.DAY), any())).thenReturn(new AllMonitors("24h", FROM, TO,
                MaintenanceExclusion.EXACT, FROM, List.of(new MonitorRow(3L, "Example", null, 0, 0))));

        mvc.perform(get("/api/uptime").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.window").value("24h"))
                .andExpect(jsonPath("$.monitors[0].monitorId").value(3))
                .andExpect(jsonPath("$.monitors[0].uptime").doesNotExist());
    }

    @Test
    void listTakesTheOtherWindows() throws Exception {
        mvc.perform(get("/api/uptime?window=90d").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk());

        verify(service).forAll(eq(UptimeWindow.QUARTER), any());
    }

    @Test
    void unknownWindowIs400() throws Exception {
        mvc.perform(get("/api/uptime?window=1y").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/uptime")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/monitors/3/uptime")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
