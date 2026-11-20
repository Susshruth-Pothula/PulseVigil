package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the checker against local TLS servers with certificates made by the JDK's keytool,
 * so the tests don't need the internet.
 */
class TlsCheckerTest {

    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    static Path dir;

    private static KeyStore valid;
    private static KeyStore expiringSoon;
    private static KeyStore expired;
    private static KeyStore wrongHost;
    private static TlsChecker checker;

    private final List<ServerSocket> servers = new ArrayList<>();

    @BeforeAll
    static void createCertificates() throws Exception {
        valid = keystore("valid", "localhost", "dns:localhost,ip:127.0.0.1", "365", null);
        expiringSoon = keystore("soon", "localhost", "dns:localhost,ip:127.0.0.1", "5", null);
        expired = keystore("expired", "localhost", "dns:localhost,ip:127.0.0.1", "10", "-30d");
        wrongHost = keystore("wronghost", "other.example", "dns:other.example", "365", null);

        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        for (KeyStore store : List.of(valid, expiringSoon, expired, wrongHost)) {
            String alias = store.aliases().nextElement();
            trusted.setCertificateEntry(alias + trusted.size(), store.getCertificate(alias));
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        SSLContext clientContext = SSLContext.getInstance("TLS");
        clientContext.init(null, trust.getTrustManagers(), null);
        checker = new TlsChecker(clientContext, 14);
    }

    @AfterEach
    void stopServers() throws IOException {
        for (ServerSocket server : servers) {
            server.close();
        }
    }

    @Test
    void validCertificateIsUp() throws Exception {
        CheckOutcome outcome = checker.check(job("127.0.0.1:" + tlsServer(valid), 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.UP);
        assertThat(outcome.error()).isNull();
        assertThat(outcome.statusCode()).isNull();
    }

    @Test
    void certificateExpiringSoonIsDown() throws Exception {
        CheckOutcome outcome = checker.check(job("127.0.0.1:" + tlsServer(expiringSoon), 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).startsWith("Certificate expires in 4 days");
    }

    @Test
    void expiredCertificateIsDown() throws Exception {
        CheckOutcome outcome = checker.check(job("127.0.0.1:" + tlsServer(expired), 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).startsWith("Certificate expired on");
    }

    @Test
    void certificateForAnotherHostIsDown() throws Exception {
        CheckOutcome outcome = checker.check(job("127.0.0.1:" + tlsServer(wrongHost), 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).startsWith("TLS handshake failed");
    }

    @Test
    void untrustedCertificateIsDown() throws Exception {
        TlsChecker defaultTrust = new TlsChecker(SSLContext.getDefault(), 14);

        CheckOutcome outcome = defaultTrust.check(job("127.0.0.1:" + tlsServer(valid), 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).startsWith("TLS handshake failed");
    }

    @Test
    void serverWithoutTlsIsDown() throws Exception {
        int port = plainServer(socket -> {
            OutputStream out = socket.getOutputStream();
            out.write("hello, this is not TLS\r\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();
        });

        CheckOutcome outcome = checker.check(job("127.0.0.1:" + port, 5000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isNotBlank();
    }

    @Test
    void silentServerTimesOut() throws Exception {
        int port = plainServer(socket -> {
            InputStream in = socket.getInputStream();
            in.readAllBytes();
        });

        CheckOutcome outcome = checker.check(job("127.0.0.1:" + port, 300));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Timed out after 300 ms");
    }

    @Test
    void refusedConnectionIsDown() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }

        CheckOutcome outcome = checker.check(job("127.0.0.1:" + closedPort, 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isNotBlank();
    }

    @Test
    void unknownHostIsDown() {
        CheckOutcome outcome = checker.check(job("no-such-host.invalid", 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Unknown host: no-such-host.invalid");
    }

    @Test
    void targetFormats() {
        assertThat(TlsChecker.parseTarget("example.com")).satisfies(a -> hostAndPort(a, "example.com", 443));
        assertThat(TlsChecker.parseTarget("example.com:8443")).satisfies(a -> hostAndPort(a, "example.com", 8443));
        assertThat(TlsChecker.parseTarget("https://example.com/path")).satisfies(a -> hostAndPort(a, "example.com", 443));
        assertThat(TlsChecker.parseTarget("https://example.com:9443")).satisfies(a -> hostAndPort(a, "example.com", 9443));
        assertThatThrownBy(() -> TlsChecker.parseTarget("not a host")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void expiryWarningLimit() {
        Instant now = Instant.parse("2026-11-20T12:00:00Z");

        assertThat(TlsChecker.evaluate(now.plus(Duration.ofDays(30)), now, 14, 10).status()).isEqualTo(CheckStatus.UP);
        assertThat(TlsChecker.evaluate(now.plus(Duration.ofDays(14)), now, 14, 10).status()).isEqualTo(CheckStatus.UP);

        CheckOutcome soon = TlsChecker.evaluate(now.plus(Duration.ofDays(13)), now, 14, 10);
        assertThat(soon.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(soon.error()).isEqualTo("Certificate expires in 13 days (2026-12-03)");

        CheckOutcome gone = TlsChecker.evaluate(now.minus(Duration.ofDays(2)), now, 14, 10);
        assertThat(gone.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(gone.error()).isEqualTo("Certificate expired on 2026-11-18");
    }

    private static void hostAndPort(InetSocketAddress address, String host, int port) {
        assertThat(address.getHostString()).isEqualTo(host);
        assertThat(address.getPort()).isEqualTo(port);
    }

    private int tlsServer(KeyStore keyStore) throws Exception {
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, PASSWORD);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keys.getKeyManagers(), null, null);
        SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory()
                .createServerSocket(0, 50, InetAddress.getLoopbackAddress());
        return serve(server, socket -> ((SSLSocket) socket).startHandshake());
    }

    private int plainServer(Handler handler) throws IOException {
        return serve(new ServerSocket(0, 50, InetAddress.getLoopbackAddress()), handler);
    }

    private int serve(ServerSocket server, Handler handler) {
        servers.add(server);
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    handler.handle(socket);
                } catch (IOException e) {
                    // the client closing early or a failed handshake is expected in some tests
                }
            }
        });
        return server.getLocalPort();
    }

    private static KeyStore keystore(String name, String commonName, String san, String validityDays,
                                     String startDate) throws Exception {
        Path file = dir.resolve(name + ".p12");
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", name, "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=" + commonName, "-ext", "SAN=" + san, "-validity", validityDays,
                "-keystore", file.toString(), "-storetype", "PKCS12",
                "-storepass", new String(PASSWORD), "-keypass", new String(PASSWORD)));
        if (startDate != null) {
            command.addAll(List.of("-startdate", startDate));
        }
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(file)) {
            keyStore.load(in, PASSWORD);
        }
        return keyStore;
    }

    private static CheckJob job(String target, int timeoutMs) {
        return new CheckJob(1L, MonitorType.TLS, target, timeoutMs, null, Instant.now());
    }

    @FunctionalInterface
    private interface Handler {
        void handle(Socket socket) throws IOException;
    }
}
