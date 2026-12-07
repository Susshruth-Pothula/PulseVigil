package io.github.susshruthpothula.pulsevigil.status;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PublicStatusControllerTest {

    @Autowired
    private MockMvc mvc;

    @Test
    void anyoneCanReadTheStatusPage() throws Exception {
        mvc.perform(get("/api/public/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Status"))
                .andExpect(jsonPath("$.overall").exists())
                .andExpect(header().string("Cache-Control", containsString("max-age=30")))
                .andExpect(header().string("Cache-Control", containsString("public")));
    }

    @Test
    void onlyReadingIsOpen() throws Exception {
        mvc.perform(post("/api/public/status")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/public/status")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/public/status")).andExpect(status().isUnauthorized());
    }

    @Test
    void theRestOfTheApiStillNeedsALogin() throws Exception {
        mvc.perform(get("/api/monitors")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/incidents")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/uptime")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/maintenance-windows")).andExpect(status().isUnauthorized());
    }
}
