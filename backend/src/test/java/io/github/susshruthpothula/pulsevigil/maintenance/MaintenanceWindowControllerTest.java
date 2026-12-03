package io.github.susshruthpothula.pulsevigil.maintenance;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.susshruthpothula.pulsevigil.auth.ApiKeyService;
import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.SecurityConfig;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow.Status;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindowService.StatusFilter;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(MaintenanceWindowController.class)
@Import({SecurityConfig.class, TokenService.class})
class MaintenanceWindowControllerTest {

    private static final Instant START = Instant.parse("2026-12-04T22:00:00Z");
    private static final Instant END = Instant.parse("2026-12-04T23:30:00Z");
    private static final String VALID = """
            {"title": "Database upgrade", "startsAt": "2026-12-04T22:00:00Z", "endsAt": "2026-12-04T23:30:00Z",
             "monitorIds": [1, 2]}
            """;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private TokenService tokens;

    @MockitoBean
    private MaintenanceWindowService service;

    @MockitoBean
    private ApiKeyService apiKeys;

    private final MaintenanceWindowResponse window = new MaintenanceWindowResponse(5L, "Database upgrade", START, END,
            Status.UPCOMING, List.of(1L, 2L), "someone", START.minusSeconds(3600), START.minusSeconds(3600));

    @Test
    void viewerCanListAndReadWindows() throws Exception {
        when(service.list(eq(StatusFilter.ACTIVE), eq(10), any())).thenReturn(List.of(window));
        when(service.get(eq(5L), any())).thenReturn(window);

        mvc.perform(get("/api/maintenance-windows?status=active&limit=10")
                        .header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(5))
                .andExpect(jsonPath("$[0].status").value("UPCOMING"))
                .andExpect(jsonPath("$[0].monitorIds[1]").value(2))
                .andExpect(jsonPath("$[0].startsAt").value("2026-12-04T22:00:00Z"));
        mvc.perform(get("/api/maintenance-windows/5").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Database upgrade"));
    }

    @Test
    void listDefaultsToAllAndFifty() throws Exception {
        mvc.perform(get("/api/maintenance-windows").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isOk());

        verify(service).list(eq(StatusFilter.ALL), eq(50), any());
    }

    @Test
    void unknownStatusIs400() throws Exception {
        mvc.perform(get("/api/maintenance-windows?status=soon").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void viewerCantChangeWindows() throws Exception {
        mvc.perform(post("/api/maintenance-windows").header("Authorization", bearer(Role.VIEWER))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/maintenance-windows/5").header("Authorization", bearer(Role.VIEWER))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/maintenance-windows/5").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/maintenance-windows/5/end").header("Authorization", bearer(Role.VIEWER)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(get("/api/maintenance-windows")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void adminCreatesAWindowAsThemselves() throws Exception {
        when(service.create(any(), eq("someone"), any())).thenReturn(window);

        mvc.perform(post("/api/maintenance-windows").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/maintenance-windows/5"))
                .andExpect(jsonPath("$.createdBy").value("someone"));

        verify(service).create(eq(new MaintenanceWindowRequest("Database upgrade", START, END, List.of(1L, 2L))),
                eq("someone"), any());
    }

    @Test
    void missingFieldsAre400() throws Exception {
        mvc.perform(post("/api/maintenance-windows").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \" \", \"monitorIds\": []}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists())
                .andExpect(jsonPath("$.errors.startsAt").exists())
                .andExpect(jsonPath("$.errors.endsAt").exists())
                .andExpect(jsonPath("$.errors.monitorIds").exists());
        verifyNoInteractions(service);
    }

    @Test
    void ruleBrokenInTheServiceIs400WithTheReason() throws Exception {
        when(service.create(any(), any(), any())).thenThrow(new BadRequestException("Unknown monitors: 9"));

        mvc.perform(post("/api/maintenance-windows").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Unknown monitors: 9"));
    }

    @Test
    void changingAStartedWindowIs409() throws Exception {
        when(service.update(anyLong(), any(), any())).thenThrow(new ConflictException("has already started"));

        mvc.perform(put("/api/maintenance-windows/5").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content(VALID))
                .andExpect(status().isConflict());
    }

    @Test
    void adminCanEndAndDelete() throws Exception {
        when(service.end(eq(5L), eq("someone"), any())).thenReturn(window);

        mvc.perform(post("/api/maintenance-windows/5/end").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(5));
        mvc.perform(delete("/api/maintenance-windows/5").header("Authorization", bearer(Role.ADMIN)))
                .andExpect(status().isNoContent());

        verify(service).delete(eq(5L), any());
    }

    @Test
    void tooManyMonitorsIs400() throws Exception {
        String ids = String.join(",", Collections.nCopies(101, "1"));

        mvc.perform(post("/api/maintenance-windows").header("Authorization", bearer(Role.ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\": \"x\", \"startsAt\": \"2026-12-04T22:00:00Z\","
                                + " \"endsAt\": \"2026-12-04T23:00:00Z\", \"monitorIds\": [" + ids + "]}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    private String bearer(Role role) {
        return "Bearer " + tokens.issue("someone", role).value();
    }
}
