package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The client must connect to exactly the address the guarded resolver checked, while TLS still checks the
 * certificate against the hostname from the URL. "hooks.test" doesn't exist in real DNS (.test is reserved),
 * so a request can only reach the local server through the answers of {@link FakeDns}.
 */
class WebhookHttpClientTest {

    private static final char[] PASSWORD = "changeit".toCharArray();
    private static final Duration CONNECT = Duration.ofSeconds(2);
    private static final Duration REQUEST = Duration.ofSeconds(2);

    @TempDir
    static Path dir;

    // certificate only for the name hooks.test, no IP address in it
    private static KeyStore hooksCertificate;
    private static SSLContext trustsHooksCertificate;

    private final List<String> hostHeaders = new CopyOnWriteArrayList<>();
    private final List<AutoCloseable> servers = new ArrayList<>();
    private WebhookHttpClient client;
    private volatile boolean closeConnections;

    @BeforeAll
    static void createCertificate() throws Exception {
        hooksCertificate = keystore("hooks", "hooks.test", "dns:hooks.test");
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("hooks", hooksCertificate.getCertificate("hooks"));
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        trustsHooksCertificate = SSLContext.getInstance("TLS");
        trustsHooksCertificate.init(null, trust.getTrustManagers(), null);
    }

    @AfterEach
    void stop() throws Exception {
        if (client != null) {
            client.close();
        }
        for (AutoCloseable server : servers) {
            server.close();
        }
    }

    @Test
    void connectsToTheCheckedAddressAndVerifiesTheUrlHostname() throws Exception {
        int port = httpsServer(200);
        FakeDns dns = new FakeDns().answer("hooks.test", "127.0.0.1");
        client = client(dns, true);

        int status = client.post("https://hooks.test:" + port + "/alert", Map.of(), "{}").status();

        assertThat(status).isEqualTo(200);
        // the only lookup was the guarded one, and the request still names hooks.test
        assertThat(dns.lookups).containsExactly("hooks.test");
        assertThat(hostHeaders).containsExactly("hooks.test:" + port);
    }

    @Test
    void certificateIsCheckedAgainstTheUrlHostnameNotTheAddress() throws Exception {
        int port = httpsServer(200);
        // same address, but a name the certificate isn't for
        FakeDns dns = new FakeDns().answer("other.test", "127.0.0.1");
        client = client(dns, true);

        assertThatThrownBy(() -> client.post("https://other.test:" + port + "/alert", Map.of(), "{}"))
                .isInstanceOf(SSLException.class);
        assertThat(hostHeaders).isEmpty();
    }

    @Test
    void blockedAnswerNeverConnects() throws Exception {
        httpsServer(200);
        FakeDns dns = new FakeDns().answer("hooks.test", "169.254.169.254");
        client = client(dns, true);

        assertThatThrownBy(() -> client.post("https://hooks.test/alert", Map.of(), "{}"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThat(hostHeaders).isEmpty();
    }

    // DNS rebinding: the first answer is fine, the next one points somewhere else. Every new connection
    // gets its own checked lookup, so the second request is refused instead of going to the new address.
    // (A kept-alive connection would be reused without a lookup, but it still goes to the checked address,
    // so the server here closes each connection to force a new one.)
    @Test
    void changedDnsAnswerIsCheckedAgain() throws Exception {
        closeConnections = true;
        int port = httpsServer(200);
        FakeDns dns = new FakeDns()
                .answer("hooks.test", "127.0.0.1")
                .answer("hooks.test", "169.254.169.254");
        client = client(dns, true);

        assertThat(client.post("https://hooks.test:" + port + "/alert", Map.of(), "{}").status()).isEqualTo(200);
        assertThatThrownBy(() -> client.post("https://hooks.test:" + port + "/alert", Map.of(), "{}"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThat(dns.lookups).containsExactly("hooks.test", "hooks.test");
        assertThat(hostHeaders).hasSize(1);
    }

    @Test
    void ipLiteralsInTheUrlAreChecked() throws Exception {
        int port = httpServer(200, null);
        client = client(new FakeDns(), false);

        assertThatThrownBy(() -> client.post("http://127.0.0.1:" + port + "/alert", Map.of(), "{}"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThatThrownBy(() -> client.post("http://169.254.169.254/latest/meta-data/", Map.of(), "{}"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThatThrownBy(() -> client.post("http://[::ffff:169.254.169.254]/", Map.of(), "{}"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThat(hostHeaders).isEmpty();
    }

    @Test
    void redirectsAreNotFollowed() throws Exception {
        int target = httpServer(200, null);
        int redirecting = httpServer(302, "http://127.0.0.1:" + target + "/elsewhere");
        client = client(new FakeDns(), true);

        assertThat(client.post("http://127.0.0.1:" + redirecting + "/alert", Map.of(), "{}").status())
                .isEqualTo(302);
        // only the first server was asked, the redirect target never saw a request
        assertThat(hostHeaders).containsExactly("127.0.0.1:" + redirecting);
    }

    @Test
    void headersAndBodyAreSent() throws Exception {
        List<String> seen = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            seen.add(exchange.getRequestMethod());
            seen.add(exchange.getRequestHeaders().getFirst("X-Test"));
            seen.add(exchange.getRequestHeaders().getFirst("User-Agent"));
            seen.add(exchange.getRequestHeaders().getFirst("Content-Type"));
            seen.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        servers.add(() -> server.stop(0));
        client = client(new FakeDns(), true);

        client.post("http://127.0.0.1:" + server.getAddress().getPort() + "/", Map.of("X-Test", "yes"),
                "{\"a\":1}");

        assertThat(seen).containsExactly("POST", "yes", WebhookHttpClient.USER_AGENT,
                "application/json; charset=UTF-8", "{\"a\":1}");
    }

    @Test
    void retryAfterHeaderIsPassedBack() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Retry-After", "120");
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.start();
        servers.add(() -> server.stop(0));
        client = client(new FakeDns(), true);

        WebhookHttpClient.Response response =
                client.post("http://127.0.0.1:" + server.getAddress().getPort() + "/", Map.of(), "{}");

        assertThat(response).isEqualTo(new WebhookHttpClient.Response(429, "120"));
    }

    // headers trickle in one byte at a time, so no single read times out. The whole request still has to stop.
    @Test
    void slowTrickleIsCutOffAtTheRequestTimeout() throws Exception {
        ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        servers.add(socket);
        Thread.ofVirtual().start(() -> {
            try (Socket connection = socket.accept()) {
                OutputStream out = connection.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nX-Slow: ".getBytes(StandardCharsets.US_ASCII));
                for (int i = 0; i < 100; i++) {
                    out.write('a');
                    out.flush();
                    Thread.sleep(300);
                }
            } catch (IOException | InterruptedException ignored) {
                // the client hung up, which is the point
            }
        });
        client = client(new FakeDns(), true);
        long start = System.nanoTime();

        assertThatThrownBy(() -> client.post("http://127.0.0.1:" + socket.getLocalPort() + "/", Map.of(), "{}"))
                .isInstanceOf(InterruptedIOException.class);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(elapsedMs).isLessThan(REQUEST.toMillis() + 2000);
    }

    private WebhookHttpClient client(FakeDns dns, boolean allowPrivate) {
        return new WebhookHttpClient(new GuardedDnsResolver(dns, allowPrivate), trustsHooksCertificate, CONNECT,
                REQUEST);
    }

    private int httpsServer(int status) throws Exception {
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(hooksCertificate, PASSWORD);
        SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keys.getKeyManagers(), null, null);
        HttpsServer server = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverContext));
        server.createContext("/", exchange -> {
            hostHeaders.add(exchange.getRequestHeaders().getFirst("Host"));
            exchange.getRequestBody().readAllBytes();
            if (closeConnections) {
                exchange.getResponseHeaders().add("Connection", "close");
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        servers.add(() -> server.stop(0));
        return server.getAddress().getPort();
    }

    private int httpServer(int status, String location) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            hostHeaders.add(exchange.getRequestHeaders().getFirst("Host"));
            exchange.getRequestBody().readAllBytes();
            if (location != null) {
                exchange.getResponseHeaders().add("Location", location);
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        servers.add(() -> server.stop(0));
        return server.getAddress().getPort();
    }

    private static KeyStore keystore(String name, String commonName, String san) throws Exception {
        Path file = dir.resolve(name + ".p12");
        Process process = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", name, "-keyalg", "RSA", "-keysize", "2048",
                "-dname", "CN=" + commonName, "-ext", "SAN=" + san, "-validity", "365",
                "-keystore", file.toString(), "-storetype", "PKCS12",
                "-storepass", new String(PASSWORD), "-keypass", new String(PASSWORD))
                .redirectErrorStream(true).start();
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
}
