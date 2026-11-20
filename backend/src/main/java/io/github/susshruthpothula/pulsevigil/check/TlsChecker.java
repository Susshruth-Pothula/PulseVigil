package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Opens a TLS connection and checks the server's certificate. The handshake rejects untrusted and
 * wrong-hostname certificates. The expiry date is checked here as well, and a certificate that expires
 * within {@code expiryWarningDays} counts as down, so there is time to renew it.
 *
 * <p>Targets can be {@code example.com}, {@code example.com:8443} or {@code https://example.com}.
 * The port defaults to 443.
 */
@Component
public class TlsChecker implements Checker {

    private static final int DEFAULT_PORT = 443;

    private final SSLContext sslContext;
    private final int expiryWarningDays;

    @Autowired
    public TlsChecker(@Value("${pulsevigil.checks.tls.expiry-warning-days}") int expiryWarningDays)
            throws NoSuchAlgorithmException {
        this(SSLContext.getDefault(), expiryWarningDays);
    }

    TlsChecker(SSLContext sslContext, int expiryWarningDays) {
        this.sslContext = sslContext;
        this.expiryWarningDays = expiryWarningDays;
    }

    @Override
    public MonitorType type() {
        return MonitorType.TLS;
    }

    @Override
    public CheckOutcome check(CheckJob job) {
        InetSocketAddress address;
        try {
            address = parseTarget(job.target());
        } catch (IllegalArgumentException e) {
            return CheckOutcome.down(0, null, "Invalid target: " + job.target());
        }

        long start = System.nanoTime();
        InetSocketAddress resolved = new InetSocketAddress(address.getHostString(), address.getPort());
        if (resolved.isUnresolved()) {
            return CheckOutcome.down(elapsedMs(start), null, "Unknown host: " + address.getHostString());
        }
        try (Socket plain = new Socket()) {
            plain.connect(resolved, job.timeoutMs());
            plain.setSoTimeout(job.timeoutMs());
            try (SSLSocket tls = (SSLSocket) sslContext.getSocketFactory()
                    .createSocket(plain, address.getHostString(), address.getPort(), false)) {
                SSLParameters parameters = tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(parameters);
                tls.startHandshake();
                X509Certificate certificate = (X509Certificate) tls.getSession().getPeerCertificates()[0];
                return evaluate(certificate.getNotAfter().toInstant(), Instant.now(), expiryWarningDays, elapsedMs(start));
            }
        } catch (SocketTimeoutException e) {
            return CheckOutcome.down(elapsedMs(start), null, "Timed out after " + job.timeoutMs() + " ms");
        } catch (SSLException e) {
            return CheckOutcome.down(elapsedMs(start), null, "TLS handshake failed: " + describe(e));
        } catch (IOException e) {
            return CheckOutcome.down(elapsedMs(start), null, describe(e));
        }
    }

    static InetSocketAddress parseTarget(String target) {
        String withScheme = target.contains("://") ? target : "tls://" + target;
        URI uri = URI.create(withScheme);
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("No host in " + target);
        }
        int port = uri.getPort() == -1 ? DEFAULT_PORT : uri.getPort();
        return InetSocketAddress.createUnresolved(uri.getHost(), port);
    }

    static CheckOutcome evaluate(Instant notAfter, Instant now, int expiryWarningDays, int elapsedMs) {
        LocalDate expiry = LocalDate.ofInstant(notAfter, ZoneOffset.UTC);
        // Java doesn't check the dates of a certificate it trusts directly (e.g. a self-signed one),
        // so don't count on the handshake to catch every expired certificate.
        if (!notAfter.isAfter(now)) {
            return CheckOutcome.down(elapsedMs, null, "Certificate expired on " + expiry);
        }
        long daysLeft = Duration.between(now, notAfter).toDays();
        if (daysLeft < expiryWarningDays) {
            return CheckOutcome.down(elapsedMs, null, "Certificate expires in " + daysLeft + " days (" + expiry + ")");
        }
        return CheckOutcome.up(elapsedMs, null);
    }

    private static int elapsedMs(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }

    private static String describe(IOException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
