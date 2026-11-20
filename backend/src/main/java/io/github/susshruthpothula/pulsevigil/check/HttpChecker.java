package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Sends a GET request to the monitor's URL and follows redirects.
 * Without an expected status, any 2xx or 3xx response counts as up.
 */
@Component
public class HttpChecker implements Checker {

    private static final String USER_AGENT = "PulseVigil/0.1";

    private final HttpClient client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public MonitorType type() {
        return MonitorType.HTTP;
    }

    @Override
    public CheckOutcome check(CheckJob job) {
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(job.target()))
                    .GET()
                    .timeout(Duration.ofMillis(job.timeoutMs()))
                    .header("User-Agent", USER_AGENT)
                    .build();
        } catch (IllegalArgumentException e) {
            return CheckOutcome.down(0, null, "Invalid URL: " + job.target());
        }

        long start = System.nanoTime();
        try {
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            return outcome(response.statusCode(), job.expectedStatus(), elapsedMs(start));
        } catch (HttpTimeoutException e) {
            return CheckOutcome.down(elapsedMs(start), null, "Timed out after " + job.timeoutMs() + " ms");
        } catch (IOException e) {
            return CheckOutcome.down(elapsedMs(start), null, describe(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return CheckOutcome.down(elapsedMs(start), null, "Interrupted");
        }
    }

    static CheckOutcome outcome(int statusCode, Integer expectedStatus, int elapsedMs) {
        if (expectedStatus != null) {
            return statusCode == expectedStatus
                    ? CheckOutcome.up(elapsedMs, statusCode)
                    : CheckOutcome.down(elapsedMs, statusCode, "Expected " + expectedStatus + " but got " + statusCode);
        }
        return statusCode >= 200 && statusCode < 400
                ? CheckOutcome.up(elapsedMs, statusCode)
                : CheckOutcome.down(elapsedMs, statusCode, "Got " + statusCode);
    }

    private static int elapsedMs(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }

    // some IOExceptions (e.g. connection refused) have no message, so fall back to the exception name
    private static String describe(IOException e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }
}
