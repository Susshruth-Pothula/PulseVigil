package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.susshruthpothula.pulsevigil.webhook.WebhookAddressPolicy.Kind;
import java.net.Inet6Address;
import java.net.InetAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

// Only literal addresses, so no DNS lookups happen here.
class WebhookAddressPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "8.8.8.8", "1.1.1.1", "93.184.216.34",
            "100.63.255.255",       // just below 100.64/10
            "100.128.0.0",          // just above it
            "172.15.255.255", "172.32.0.0",   // around 172.16/12
            "169.253.255.255", "169.255.0.0", // around 169.254/16
            "198.17.255.255", "198.20.0.0",   // around 198.18/15
            "223.255.255.255",                // just below multicast
            "2606:4700:4700::1111", "2a00:1450:4001::200e",
            "64:ff9b::808:808"                // NAT64 to 8.8.8.8
    })
    void publicAddresses(String address) throws Exception {
        assertThat(WebhookAddressPolicy.classify(InetAddress.getByName(address))).isEqualTo(Kind.PUBLIC);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "10.0.0.1", "10.255.255.255",
            "172.16.0.1", "172.31.255.255",
            "192.168.0.1", "192.168.255.255",
            "127.0.0.1", "127.255.255.254",
            "100.64.0.1", "100.127.255.255",
            "::1", "fc00::1", "fd12:3456:789a::1",
            "::ffff:10.0.0.1",                // IPv4-mapped, judged as 10.0.0.1
            "64:ff9b::7f00:1"                 // NAT64 to 127.0.0.1
    })
    void privateAddresses(String address) throws Exception {
        assertThat(WebhookAddressPolicy.classify(InetAddress.getByName(address))).isEqualTo(Kind.PRIVATE);
    }

    @ParameterizedTest
    @CsvSource({
            "169.254.169.254, cloud metadata",
            "169.254.0.1, link-local",
            "100.100.100.200, Alibaba metadata inside 100.64/10",
            "168.63.129.16, Azure platform address",
            "0.0.0.0, this network",
            "0.1.2.3, this network",
            "192.0.0.8, IETF protocol assignments",
            "192.0.2.1, documentation",
            "192.88.99.1, 6to4 relay",
            "198.18.0.1, benchmarking",
            "198.19.255.255, benchmarking",
            "198.51.100.7, documentation",
            "203.0.113.9, documentation",
            "224.0.0.1, multicast",
            "239.255.255.250, multicast",
            "240.0.0.1, reserved",
            "255.255.255.255, broadcast",
            "::, unspecified",
            "::7f00:1, IPv4-compatible (deprecated)",
            "fe80::1, IPv6 link-local",
            "fec0::1, IPv6 site-local (deprecated)",
            "ff02::1, IPv6 multicast",
            "100::1, discard-only",
            "fd00:ec2::254, AWS metadata inside fc00::/7",
            "::ffff:169.254.169.254, IPv4-mapped metadata",
            "64:ff9b::a9fe:a9fe, NAT64 to metadata",
            "64:ff9b:1::1, local-use NAT64",
            "2001::1, Teredo",
            "2001:2::1, benchmarking",
            "2001:db8::1, documentation",
            "2002:a9fe:a9fe::1, 6to4 with metadata inside",
            "3fff::1, documentation"
    })
    void blockedAddresses(String address, String why) throws Exception {
        assertThat(WebhookAddressPolicy.classify(InetAddress.getByName(address))).as(why).isEqualTo(Kind.BLOCKED);
    }

    // getByName turns ::ffff:a.b.c.d into an IPv4 address, but an Inet6Address can still hold one
    @Test
    void ipv4MappedInsideAnInet6AddressIsJudgedByTheIpv4Part() throws Exception {
        assertThat(WebhookAddressPolicy.classify(mapped(169, 254, 169, 254))).isEqualTo(Kind.BLOCKED);
        assertThat(WebhookAddressPolicy.classify(mapped(10, 0, 0, 1))).isEqualTo(Kind.PRIVATE);
        assertThat(WebhookAddressPolicy.classify(mapped(8, 8, 8, 8))).isEqualTo(Kind.PUBLIC);
    }

    @Test
    void privateNeedsTheOptIn() throws Exception {
        InetAddress lan = InetAddress.getByName("192.168.1.10");

        assertThat(WebhookAddressPolicy.isAllowed(lan, false)).isFalse();
        assertThat(WebhookAddressPolicy.isAllowed(lan, true)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"169.254.169.254", "100.100.100.200", "fd00:ec2::254", "fe80::1", "0.0.0.0"})
    void theOptInNeverAllowsMetadataOrLinkLocal(String address) throws Exception {
        assertThat(WebhookAddressPolicy.isAllowed(InetAddress.getByName(address), true)).isFalse();
    }

    @Test
    void publicIsAllowedEitherWay() throws Exception {
        InetAddress google = InetAddress.getByName("8.8.8.8");

        assertThat(WebhookAddressPolicy.isAllowed(google, false)).isTrue();
        assertThat(WebhookAddressPolicy.isAllowed(google, true)).isTrue();
    }

    private static Inet6Address mapped(int a, int b, int c, int d) throws Exception {
        byte[] bytes = new byte[16];
        bytes[10] = (byte) 0xff;
        bytes[11] = (byte) 0xff;
        bytes[12] = (byte) a;
        bytes[13] = (byte) b;
        bytes[14] = (byte) c;
        bytes[15] = (byte) d;
        Inet6Address address = Inet6Address.getByAddress(null, bytes, 0);
        assertThat(address).isInstanceOf(Inet6Address.class);
        return address;
    }
}
