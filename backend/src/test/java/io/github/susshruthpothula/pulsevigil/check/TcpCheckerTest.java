package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TcpCheckerTest {

    private final TcpChecker checker = new TcpChecker();

    @Test
    void openPortIsUp() throws IOException {
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            CheckOutcome outcome = checker.check(job("127.0.0.1:" + server.getLocalPort()));

            assertThat(outcome.status()).isEqualTo(CheckStatus.UP);
            assertThat(outcome.error()).isNull();
            assertThat(outcome.statusCode()).isNull();
        }
    }

    @Test
    void closedPortIsDown() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        CheckOutcome outcome = checker.check(job("127.0.0.1:" + closedPort));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isNotBlank();
    }

    @Test
    void unknownHostIsDown() {
        CheckOutcome outcome = checker.check(job("no-such-host.invalid:5432"));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Unknown host: no-such-host.invalid");
    }

    @Test
    void targetWithoutPortIsDown() {
        CheckOutcome outcome = checker.check(job("example.com"));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Invalid target, expected host:port: example.com");
    }

    @Test
    void targetFormats() {
        InetSocketAddress address = TcpChecker.parseTarget("db.example.com:5432");
        assertThat(address.getHostString()).isEqualTo("db.example.com");
        assertThat(address.getPort()).isEqualTo(5432);

        assertThat(TcpChecker.parseTarget("[::1]:6379").getPort()).isEqualTo(6379);
        assertThatThrownBy(() -> TcpChecker.parseTarget("example.com")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TcpChecker.parseTarget("not a host:80")).isInstanceOf(IllegalArgumentException.class);
    }

    private static CheckJob job(String target) {
        return new CheckJob(1L, MonitorType.TCP, target, 2000, null, Instant.now());
    }
}
