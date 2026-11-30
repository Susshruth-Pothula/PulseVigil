package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpCheckerTest {

    private final HttpChecker checker = new HttpChecker();
    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        respond("/ok", 200);
        respond("/no-content", 204);
        respond("/missing", 404);
        respond("/error", 500);
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/agent", exchange -> {
            String agent = exchange.getRequestHeaders().getFirst("User-Agent");
            exchange.sendResponseHeaders("PulseVigil/0.1".equals(agent) ? 200 : 400, -1);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void okResponseIsUp() {
        CheckOutcome outcome = checker.check(job(baseUrl + "/ok", null, 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.UP);
        assertThat(outcome.statusCode()).isEqualTo(200);
        assertThat(outcome.error()).isNull();
        assertThat(outcome.responseTimeMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void serverErrorIsDown() {
        CheckOutcome outcome = checker.check(job(baseUrl + "/error", null, 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.statusCode()).isEqualTo(500);
        assertThat(outcome.error()).isEqualTo("Got 500");
    }

    @Test
    void notFoundIsDownByDefault() {
        assertThat(checker.check(job(baseUrl + "/missing", null, 5000)).status()).isEqualTo(CheckStatus.DOWN);
    }

    @Test
    void expectedStatusIsUsedWhenSet() {
        assertThat(checker.check(job(baseUrl + "/missing", 404, 5000)).status()).isEqualTo(CheckStatus.UP);

        CheckOutcome outcome = checker.check(job(baseUrl + "/no-content", 200, 5000));
        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Expected 200 but got 204");
    }

    @Test
    void redirectsAreFollowed() {
        CheckOutcome outcome = checker.check(job(baseUrl + "/redirect", null, 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.UP);
        assertThat(outcome.statusCode()).isEqualTo(200);
    }

    @Test
    void slowResponseTimesOut() {
        CheckOutcome outcome = checker.check(job(baseUrl + "/slow", null, 300));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.statusCode()).isNull();
        assertThat(outcome.error()).isEqualTo("Timed out after 300 ms");
        // The HTTP client's timeout can fire a few ms early (as low as 295 ms in repeated runs),
        // so allow a bit under 300. Well below 2000 means it didn't wait for the slow response.
        assertThat(outcome.responseTimeMs()).isBetween(280, 1900);
    }

    @Test
    void refusedConnectionIsDown() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        CheckOutcome outcome = checker.check(job("http://127.0.0.1:" + closedPort + "/", null, 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.statusCode()).isNull();
        assertThat(outcome.error()).isNotBlank();
    }

    @Test
    void invalidUrlIsDown() {
        CheckOutcome outcome = checker.check(job("example.com", null, 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Invalid URL: example.com");
    }

    @Test
    void sendsItsOwnUserAgent() {
        assertThat(checker.check(job(baseUrl + "/agent", null, 5000)).status()).isEqualTo(CheckStatus.UP);
    }

    private void respond(String path, int status) {
        server.createContext(path, exchange -> {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
    }

    private static CheckJob job(String target, Integer expectedStatus, int timeoutMs) {
        return new CheckJob(1L, MonitorType.HTTP, target, timeoutMs, expectedStatus, Instant.now());
    }
}
