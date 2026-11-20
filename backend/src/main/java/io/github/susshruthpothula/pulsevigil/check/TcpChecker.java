package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import org.springframework.stereotype.Component;

/**
 * Checks that a TCP port accepts connections, e.g. a database or mail server.
 * The target is {@code host:port}. The connection is closed straight away without sending anything.
 */
@Component
public class TcpChecker implements Checker {

    @Override
    public MonitorType type() {
        return MonitorType.TCP;
    }

    @Override
    public CheckOutcome check(CheckJob job) {
        InetSocketAddress target;
        try {
            target = parseTarget(job.target());
        } catch (IllegalArgumentException e) {
            return CheckOutcome.down(0, null, "Invalid target, expected host:port: " + job.target());
        }

        long start = System.nanoTime();
        InetSocketAddress resolved = new InetSocketAddress(target.getHostString(), target.getPort());
        if (resolved.isUnresolved()) {
            return CheckOutcome.down(elapsedMs(start), null, "Unknown host: " + target.getHostString());
        }
        try (Socket socket = new Socket()) {
            socket.connect(resolved, job.timeoutMs());
            return CheckOutcome.up(elapsedMs(start), null);
        } catch (SocketTimeoutException e) {
            return CheckOutcome.down(elapsedMs(start), null, "Timed out after " + job.timeoutMs() + " ms");
        } catch (IOException e) {
            String message = e.getMessage();
            return CheckOutcome.down(elapsedMs(start), null,
                    message == null || message.isBlank() ? e.getClass().getSimpleName() : message);
        }
    }

    static InetSocketAddress parseTarget(String target) {
        URI uri = URI.create("tcp://" + target);
        if (uri.getHost() == null || uri.getPort() == -1) {
            throw new IllegalArgumentException("Expected host:port but got " + target);
        }
        return InetSocketAddress.createUnresolved(uri.getHost(), uri.getPort());
    }

    private static int elapsedMs(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }
}
