package io.github.susshruthpothula.pulsevigil.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.auth.Role;
import io.github.susshruthpothula.pulsevigil.auth.TokenService;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

class MetricsEndpointTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private static HttpResponse<String> get(int port, String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void assertNoMetrics(HttpResponse<String> response) {
        assertThat(response.statusCode() / 100).as("status %s", response.statusCode()).isNotEqualTo(2);
        assertThat(response.body()).doesNotContain("# HELP").doesNotContain("pulsevigil_")
                .doesNotContain("jvm_");
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
    @AutoConfigureMetrics
    class OnItsOwnPort {

        @LocalServerPort
        private int apiPort;

        @Autowired
        private ManagementPort management;

        @Autowired
        private TokenService tokens;

        @Autowired
        private MonitorRepository monitors;

        @Test
        void metricsAreServedOnTheManagementPort() throws Exception {
            assertThat(management.port()).isPositive().isNotEqualTo(apiPort);

            HttpResponse<String> scrape = get(management.port(), "/actuator/prometheus", null);

            assertThat(scrape.statusCode()).isEqualTo(200);
            assertThat(scrape.body()).contains("# HELP", "pulsevigil_incidents_open{application=\"pulsevigil\"}",
                    "pulsevigil_live_connections{application=\"pulsevigil\"}", "jvm_memory_used_bytes");
        }

        @Test
        void healthStaysOpenOnTheManagementPort() throws Exception {
            assertThat(get(management.port(), "/actuator/health", null).statusCode()).isEqualTo(200);
        }

        @Test
        void theApiPortNeverServesMetrics() throws Exception {
            String admin = tokens.issue("zz-metrics-admin", Role.ADMIN).value();

            assertNoMetrics(get(apiPort, "/actuator/prometheus", null));
            assertNoMetrics(get(apiPort, "/actuator/prometheus", admin));
        }

        @Test
        void noMonitorNameOrIdEndsUpInTheMetrics() throws Exception {
            Monitor secret = monitors.save(new Monitor("zz-secret-name", MonitorType.HTTP,
                    "https://zz-secret-host.example", 60, 5000, null, true));
            try {
                String viewer = tokens.issue("zz-metrics-viewer", Role.VIEWER).value();
                assertThat(get(apiPort, "/api/monitors/" + secret.getId(), viewer).statusCode()).isEqualTo(200);

                String scrape = get(management.port(), "/actuator/prometheus", null).body();

                assertThat(scrape).contains("uri=\"/api/monitors/{id}\"")
                        .doesNotContain("zz-secret-name", "zz-secret-host", "/api/monitors/" + secret.getId() + "\"",
                                "monitor_id=", "monitor=", "name=\"zz");
            } finally {
                monitors.delete(secret);
            }
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "management.server.port=")
    @AutoConfigureMetrics
    class PutBackOnTheApiPortByMistake {

        @LocalServerPort
        private int apiPort;

        @Autowired
        private ManagementPort management;

        @Autowired
        private TokenService tokens;

        @Test
        void metricsAreStillRefused() throws Exception {
            assertThat(management.port()).isEqualTo(-1);
            String admin = tokens.issue("zz-metrics-admin", Role.ADMIN).value();

            assertNoMetrics(get(apiPort, "/actuator/prometheus", null));
            assertNoMetrics(get(apiPort, "/actuator/prometheus", admin));
        }

        @Test
        void healthStillWorks() throws Exception {
            assertThat(get(apiPort, "/actuator/health", null).statusCode()).isEqualTo(200);
        }
    }
}
