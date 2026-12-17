package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class PublicReadRoutesTest {

    private static final Set<String> ALWAYS_OPEN = Set.of(
            "POST /api/auth/login",
            "GET /api/public/status",
            "GET /api/public/settings");

    private static final Set<String> OPEN_FOR_GUESTS = Set.of(
            "GET /api/monitors",
            "GET /api/monitors/{}",
            "GET /api/monitors/{}/results",
            "GET /api/monitors/{}/results/range",
            "GET /api/monitors/{}/uptime",
            "GET /api/uptime",
            "GET /api/monitors/{}/quorum",
            "GET /api/quorum",
            "GET /api/incidents",
            "GET /api/incidents/{}",
            "GET /api/monitors/{}/incidents");

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    class WhenPublicReadIsOff {

        @Autowired
        private MockMvc mvc;

        @Autowired
        @Qualifier("requestMappingHandlerMapping")
        private RequestMappingHandlerMapping mappings;

        @Test
        void onlyLoginAndThePublicPagesAnswerWithoutAToken() throws Exception {
            assertOpenWithoutAToken(mvc, mappings, ALWAYS_OPEN);
        }

        @Test
        void theSettingsSayPublicReadIsOff() throws Exception {
            mvc.perform(get("/api/public/settings"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.publicRead").value(false));
        }
    }

    @Nested
    @SpringBootTest
    @AutoConfigureMockMvc
    @TestPropertySource(properties = "pulsevigil.public-read.enabled=true")
    class WhenPublicReadIsOn {

        @Autowired
        private MockMvc mvc;

        @Autowired
        private TokenService tokens;

        @Autowired
        @Qualifier("requestMappingHandlerMapping")
        private RequestMappingHandlerMapping mappings;

        @Test
        void exactlyTheAllowlistedGetsAnswerWithoutAToken() throws Exception {
            Set<String> open = new TreeSet<>(ALWAYS_OPEN);
            open.addAll(OPEN_FOR_GUESTS);

            assertOpenWithoutAToken(mvc, mappings, open);
        }

        @Test
        void everyAllowlistedPathIsARealRoute() {
            Set<String> routes = new TreeSet<>();
            for (Route route : routes(mappings)) {
                routes.add(route.key());
            }

            assertThat(routes).containsAll(OPEN_FOR_GUESTS);
            assertThat(OPEN_FOR_GUESTS).hasSameSizeAs(SecurityConfig.PUBLIC_READ_PATHS);
        }

        @Test
        void otherMethodsOnPublicPathsStayClosed() throws Exception {
            for (HttpMethod method : List.of(HttpMethod.HEAD, HttpMethod.OPTIONS, HttpMethod.POST, HttpMethod.PUT,
                    HttpMethod.PATCH, HttpMethod.DELETE)) {
                for (String path : List.of("/api/monitors", "/api/monitors/1", "/api/incidents/1",
                        "/api/quorum", "/api/monitors/1/results")) {
                    int status = mvc.perform(request(method, path)).andReturn().getResponse().getStatus();

                    assertThat(status).as("%s %s", method, path).isEqualTo(401);
                }
            }
        }

        @Test
        void aNewWordAfterAPublicPathIsNotPublic() throws Exception {
            for (String path : List.of("/api/monitors/export", "/api/incidents/stats", "/api/monitors/1/secrets",
                    "/api/monitors/1/results/all", "/api/monitors/abc")) {
                int status = mvc.perform(get(path)).andReturn().getResponse().getStatus();

                assertThat(status).as(path).isEqualTo(401);
            }
        }

        @Test
        void aBadOrExpiredTokenIsStill401OnPublicPaths() throws Exception {
            mvc.perform(get("/api/monitors").header("Authorization", "Bearer not-a-token"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(get("/api/monitors").header("X-API-Key", "pv_not-a-real-key"))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        void viewersAndAdminsKeepTheirRights() throws Exception {
            String viewer = "Bearer " + tokens.issue("someone", Role.VIEWER).value();
            String admin = "Bearer " + tokens.issue("someone", Role.ADMIN).value();

            mvc.perform(get("/api/maintenance-windows").header("Authorization", viewer)).andExpect(status().isOk());
            mvc.perform(get("/api/monitors").header("Authorization", viewer)).andExpect(status().isOk());
            mvc.perform(post("/api/monitors").header("Authorization", viewer)).andExpect(status().isForbidden());
            mvc.perform(get("/api/webhooks").header("Authorization", viewer)).andExpect(status().isForbidden());
            mvc.perform(get("/api/webhooks").header("Authorization", admin)).andExpect(status().isOk());
            mvc.perform(get("/api/auth/me").header("Authorization", viewer)).andExpect(status().isOk());
        }

        @Test
        void theSettingsSayPublicReadIsOn() throws Exception {
            mvc.perform(get("/api/public/settings"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.publicRead").value(true));
        }
    }

    static void assertOpenWithoutAToken(MockMvc mvc, RequestMappingHandlerMapping mappings, Set<String> open)
            throws Exception {
        List<Route> routes = routes(mappings);
        assertThat(routes).as("routes found in the route table").hasSizeGreaterThan(25);
        List<String> wrong = new ArrayList<>();
        Set<String> answered = new TreeSet<>();
        for (Route route : routes) {
            int status = mvc.perform(request(HttpMethod.valueOf(route.method()), route.examplePath()))
                    .andReturn().getResponse().getStatus();
            boolean expectedOpen = open.contains(route.key());
            if (expectedOpen) {
                answered.add(route.key());
            }
            if (expectedOpen == (status == 401 || status == 403)) {
                wrong.add(route.key() + " -> " + status);
            }
        }
        assertThat(wrong).as("routes that answered differently than expected without a token").isEmpty();
        assertThat(answered).isEqualTo(open);
    }

    static List<Route> routes(RequestMappingHandlerMapping mappings) {
        List<Route> routes = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            List<String> methodNames = methods.isEmpty()
                    ? List.of("GET", "POST", "PUT", "DELETE")
                    : methods.stream().map(Enum::name).toList();
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/")) {
                    continue;
                }
                for (String method : methodNames) {
                    routes.add(new Route(method, pattern));
                }
            }
        }
        return routes;
    }

    record Route(String method, String pattern) {

        String key() {
            return method + " " + pattern.replaceAll("\\{[^}]+}", "{}");
        }

        String examplePath() {
            return pattern.replaceAll("\\{[^}]+}", "1");
        }
    }
}
