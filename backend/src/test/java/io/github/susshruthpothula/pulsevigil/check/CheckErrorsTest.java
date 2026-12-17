package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CheckErrorsTest {

    private static final Set<String> FIXED = Set.of(CheckErrors.TIMED_OUT, CheckErrors.DNS_FAILED,
            CheckErrors.TLS_FAILED, CheckErrors.CERTIFICATE_EXPIRED, CheckErrors.CERTIFICATE_EXPIRING,
            CheckErrors.CONNECTION_FAILED, CheckErrors.INVALID_TARGET, CheckErrors.CHECK_FAILED);

    @Test
    void httpStatusesKeepOnlyTheCode() {
        assertThat(CheckErrors.forGuests("Got 503", 503)).isEqualTo("HTTP 503");
        assertThat(CheckErrors.forGuests("Expected 200 but got 404", 404)).isEqualTo("HTTP 404");
    }

    @Test
    void everyMessageOurCheckersWriteGetsACategory() {
        Map<String, String> expected = Map.ofEntries(
                Map.entry("Timed out after 5000 ms", CheckErrors.TIMED_OUT),
                Map.entry("Unknown host: db.internal", CheckErrors.DNS_FAILED),
                Map.entry("No such domain: secret-project.corp", CheckErrors.DNS_FAILED),
                Map.entry("No A or AAAA records for vpn.office.lan", CheckErrors.DNS_FAILED),
                Map.entry("DNS error: server 10.0.0.53 refused", CheckErrors.DNS_FAILED),
                Map.entry("Invalid URL: https://user:pw@intranet/admin?token=abc", CheckErrors.INVALID_TARGET),
                Map.entry("Invalid target: db.internal:5432", CheckErrors.INVALID_TARGET),
                Map.entry("Invalid target, expected host:port: 10.1.2.3", CheckErrors.INVALID_TARGET),
                Map.entry("Invalid hostname: -bad-", CheckErrors.INVALID_TARGET),
                Map.entry("TLS handshake failed: No subject alternative names matching IP address 10.0.0.5 found",
                        CheckErrors.TLS_FAILED),
                Map.entry("Certificate expired on 2026-11-01T00:00:00Z", CheckErrors.CERTIFICATE_EXPIRED),
                Map.entry("Certificate expires in 5 days (2026-12-22T00:00:00Z)", CheckErrors.CERTIFICATE_EXPIRING),
                Map.entry("Connect to 10.0.0.5:8443 failed: Connection refused", CheckErrors.CONNECTION_FAILED),
                Map.entry("Connection reset by peer", CheckErrors.CONNECTION_FAILED),
                Map.entry("No route to host (Host unreachable)", CheckErrors.CONNECTION_FAILED),
                Map.entry("java.net.ConnectException", CheckErrors.CONNECTION_FAILED),
                Map.entry("HTTP/1.1 header parser received no bytes", CheckErrors.CHECK_FAILED),
                Map.entry("Interrupted", CheckErrors.CHECK_FAILED));

        expected.forEach((error, category) ->
                assertThat(CheckErrors.forGuests(error, null)).as(error).isEqualTo(category));
    }

    @Test
    void theAnswerIsAlwaysOneOfTheFixedTextsAndNeverTheError() {
        for (String error : new String[] {"jdbc:postgresql://db.internal:5432/app password=hunter2",
                "GET https://admin.corp/api?key=sk_live_123 failed", "Something odd at 192.168.1.20",
                "Connect timed out to 10.2.3.4", "", " "}) {
            String category = CheckErrors.forGuests(error, null);

            assertThat(FIXED).as(error).contains(category);
            assertThat(category).isNotEqualTo(error);
        }
    }

    @Test
    void anUnknownErrorWithAStatusCodeShowsTheCode() {
        assertThat(CheckErrors.forGuests("upstream said no to 10.0.0.9", 502)).isEqualTo("HTTP 502");
        assertThat(CheckErrors.forGuests("odd", 1234)).isEqualTo(CheckErrors.CHECK_FAILED);
    }

    @Test
    void noErrorStaysNoError() {
        assertThat(CheckErrors.forGuests(null, 200)).isNull();
    }
}
