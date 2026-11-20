package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the checker against a tiny DNS server on localhost that answers a few made-up names,
 * so the tests don't depend on real DNS.
 */
class DnsCheckerTest {

    private static final int TYPE_A = 1;
    private static final int TYPE_AAAA = 28;

    private DatagramSocket server;
    private DnsChecker checker;

    @BeforeEach
    void startServer() throws IOException {
        server = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().start(this::serve);
        checker = new DnsChecker("127.0.0.1:" + server.getLocalPort());
    }

    @AfterEach
    void stopServer() {
        server.close();
    }

    @Test
    void nameWithAnARecordIsUp() {
        CheckOutcome outcome = checker.check(job("up.test", 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.UP);
        assertThat(outcome.error()).isNull();
        assertThat(outcome.statusCode()).isNull();
    }

    @Test
    void nameWithOnlyAnAaaaRecordIsUp() {
        assertThat(checker.check(job("v6only.test", 2000)).status()).isEqualTo(CheckStatus.UP);
    }

    @Test
    void nameWithNoAddressRecordsIsDown() {
        CheckOutcome outcome = checker.check(job("empty.test", 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("No A or AAAA records for empty.test");
    }

    @Test
    void unknownNameIsDown() {
        CheckOutcome outcome = checker.check(job("missing.test", 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("No such domain: missing.test");
    }

    @Test
    void serverThatDoesNotAnswerTimesOut() {
        CheckOutcome outcome = checker.check(job("slow.test", 300));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Timed out after 300 ms");
    }

    @Test
    void urlTargetUsesItsHost() {
        assertThat(checker.check(job("https://up.test/path", 2000)).status()).isEqualTo(CheckStatus.UP);
    }

    @Test
    void invalidHostnameIsDown() {
        CheckOutcome outcome = checker.check(job("not a host", 2000));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("Invalid hostname: not a host");
    }

    @Test
    void targetFormats() {
        assertThat(DnsChecker.parseTarget("example.com")).isEqualTo("example.com");
        assertThat(DnsChecker.parseTarget(" example.com ")).isEqualTo("example.com");
        assertThat(DnsChecker.parseTarget("https://example.com:8443/x")).isEqualTo("example.com");
        assertThatThrownBy(() -> DnsChecker.parseTarget("example.com:53")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> DnsChecker.parseTarget("")).isInstanceOf(IllegalArgumentException.class);
    }

    private static CheckJob job(String target, int timeoutMs) {
        return new CheckJob(1L, MonitorType.DNS, target, timeoutMs, null, Instant.now());
    }

    // --- fake DNS server ---

    private void serve() {
        byte[] buffer = new byte[512];
        while (!server.isClosed()) {
            try {
                DatagramPacket request = new DatagramPacket(buffer, buffer.length);
                server.receive(request);
                byte[] response = answer(Arrays.copyOf(request.getData(), request.getLength()));
                if (response != null) {
                    server.send(new DatagramPacket(response, response.length, request.getSocketAddress()));
                }
            } catch (IOException e) {
                // socket closed at the end of the test
            }
        }
    }

    private static byte[] answer(byte[] query) {
        ByteBuffer in = ByteBuffer.wrap(query);
        short id = in.getShort(0);
        in.position(12);
        StringBuilder name = new StringBuilder();
        for (int length = in.get() & 0xff; length != 0; length = in.get() & 0xff) {
            byte[] label = new byte[length];
            in.get(label);
            name.append(name.isEmpty() ? "" : ".").append(new String(label));
        }
        int type = in.getShort() & 0xffff;
        int questionEnd = in.position() + 2;
        byte[] question = Arrays.copyOfRange(query, 12, questionEnd);

        List<byte[]> records = new ArrayList<>();
        boolean exists = true;
        switch (name.toString().toLowerCase()) {
            case "up.test" -> {
                if (type == TYPE_A) {
                    records.add(new byte[] {(byte) 192, 0, 2, 1});
                }
            }
            case "v6only.test" -> {
                if (type == TYPE_AAAA) {
                    byte[] address = new byte[16];
                    address[0] = 0x20;
                    address[1] = 0x01;
                    address[2] = 0x0d;
                    address[3] = (byte) 0xb8;
                    address[15] = 1;
                    records.add(address);
                }
            }
            case "empty.test" -> {
                // the name exists but has no address records
            }
            case "slow.test" -> {
                return null;
            }
            default -> exists = false;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer header = ByteBuffer.allocate(12);
        header.putShort(id);
        header.putShort((short) (exists ? 0x8180 : 0x8183)); // response, recursion available, NOERROR or NXDOMAIN
        header.putShort((short) 1);
        header.putShort((short) records.size());
        header.putShort((short) 0);
        header.putShort((short) 0);
        out.writeBytes(header.array());
        out.writeBytes(question);
        for (byte[] address : records) {
            ByteBuffer record = ByteBuffer.allocate(12 + address.length);
            record.putShort((short) 0xc00c); // pointer to the name in the question
            record.putShort((short) type);
            record.putShort((short) 1); // class IN
            record.putInt(60); // TTL
            record.putShort((short) address.length);
            record.put(address);
            out.writeBytes(record.array());
        }
        return out.toByteArray();
    }
}
