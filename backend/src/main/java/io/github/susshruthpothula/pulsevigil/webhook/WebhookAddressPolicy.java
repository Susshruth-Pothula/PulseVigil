package io.github.susshruthpothula.pulsevigil.webhook;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

/**
 * Decides which addresses webhooks may be sent to.
 *
 * <ul>
 *   <li>PUBLIC: normal internet addresses, always allowed.</li>
 *   <li>PRIVATE: loopback and private networks. Allowed only with {@code allow-private-addresses}, for
 *       receivers on your own network.</li>
 *   <li>BLOCKED: never allowed, not even with that setting: link-local (where cloud metadata services
 *       live), known metadata addresses, "this network", multicast, documentation, benchmarking and
 *       other reserved ranges, and IPv6 ranges that carry an IPv4 address inside (6to4, Teredo).</li>
 * </ul>
 * IPv4 addresses written as IPv6 (::ffff:a.b.c.d and NAT64 64:ff9b::a.b.c.d) are judged by the IPv4 address
 * inside, so they can't be used to get around the IPv4 rules.
 */
final class WebhookAddressPolicy {

    enum Kind { PUBLIC, PRIVATE, BLOCKED }

    private WebhookAddressPolicy() {
    }

    // checked before everything else, so a range that's otherwise PRIVATE can't let these through
    private static final List<Range> METADATA = ranges(
            "169.254.169.254/32",   // AWS, GCP, Azure, Oracle, DigitalOcean... (also inside 169.254/16)
            "100.100.100.200/32",   // Alibaba Cloud, inside the shared 100.64/10 range
            "168.63.129.16/32",     // Azure platform address, looks like a public address
            "fd00:ec2::254/128");   // AWS over IPv6, inside the private fc00::/7 range

    private static final List<Range> IPV4_BLOCKED = ranges(
            "0.0.0.0/8",            // "this network"
            "169.254.0.0/16",       // link-local
            "192.0.0.0/24",         // IETF protocol assignments
            "192.0.2.0/24",         // documentation
            "192.88.99.0/24",       // old 6to4 relay
            "198.18.0.0/15",        // benchmarking
            "198.51.100.0/24",      // documentation
            "203.0.113.0/24",       // documentation
            "224.0.0.0/4",          // multicast
            "240.0.0.0/4");         // reserved, includes 255.255.255.255

    private static final List<Range> IPV4_PRIVATE = ranges(
            "10.0.0.0/8",
            "100.64.0.0/10",        // shared address space (carrier-grade NAT)
            "127.0.0.0/8",          // loopback
            "172.16.0.0/12",
            "192.168.0.0/16");

    private static final List<Range> IPV6_PRIVATE = ranges(
            "::1/128",              // loopback
            "fc00::/7");            // unique local

    // Inside 2000::/3, the global unicast block. Everything outside it (and not PRIVATE above) is blocked,
    // which covers ::, fe80::/10 link-local, fec0::/10, ff00::/8 multicast, 100::/64, 64:ff9b:1::/48 and so on.
    private static final Range IPV6_GLOBAL = range("2000::/3");
    private static final List<Range> IPV6_BLOCKED_IN_GLOBAL = ranges(
            "2001::/23",            // IETF protocol assignments, includes Teredo 2001::/32 and benchmarking
            "2001:db8::/32",        // documentation
            "2002::/16",            // 6to4, has an IPv4 address inside
            "3fff::/20");           // documentation

    private static final byte[] NAT64_PREFIX = range("64:ff9b::/96").prefix();

    static Kind classify(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address) {
            byte[] embedded = embeddedIpv4(bytes);
            if (embedded != null) {
                bytes = embedded;
            }
        }
        if (matchesAny(METADATA, bytes)) {
            return Kind.BLOCKED;
        }
        if (bytes.length == 4) {
            if (matchesAny(IPV4_BLOCKED, bytes)) {
                return Kind.BLOCKED;
            }
            return matchesAny(IPV4_PRIVATE, bytes) ? Kind.PRIVATE : Kind.PUBLIC;
        }
        if (matchesAny(IPV6_PRIVATE, bytes)) {
            return Kind.PRIVATE;
        }
        if (!IPV6_GLOBAL.matches(bytes) || matchesAny(IPV6_BLOCKED_IN_GLOBAL, bytes)) {
            return Kind.BLOCKED;
        }
        return Kind.PUBLIC;
    }

    static boolean isAllowed(InetAddress address, boolean allowPrivate) {
        Kind kind = classify(address);
        return kind == Kind.PUBLIC || (kind == Kind.PRIVATE && allowPrivate);
    }

    // ::ffff:a.b.c.d (IPv4-mapped) and 64:ff9b::a.b.c.d (NAT64) reach the IPv4 address inside
    private static byte[] embeddedIpv4(byte[] v6) {
        boolean mapped = true;
        for (int i = 0; i < 10; i++) {
            mapped &= v6[i] == 0;
        }
        mapped &= v6[10] == (byte) 0xff && v6[11] == (byte) 0xff;
        boolean nat64 = Arrays.equals(v6, 0, 12, NAT64_PREFIX, 0, 12);
        return mapped || nat64 ? Arrays.copyOfRange(v6, 12, 16) : null;
    }

    private static boolean matchesAny(List<Range> ranges, byte[] address) {
        for (Range range : ranges) {
            if (range.matches(address)) {
                return true;
            }
        }
        return false;
    }

    private static List<Range> ranges(String... cidrs) {
        return Arrays.stream(cidrs).map(WebhookAddressPolicy::range).toList();
    }

    // only ever called with the literal addresses above, so getByName doesn't do a DNS lookup
    private static Range range(String cidr) {
        int slash = cidr.indexOf('/');
        String host = cidr.substring(0, slash);
        try {
            byte[] prefix = host.contains(":") ? ipv6Bytes(host) : InetAddress.getByName(host).getAddress();
            return new Range(prefix, Integer.parseInt(cidr.substring(slash + 1)));
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Bad range " + cidr, e);
        }
    }

    // InetAddress.getByName turns some IPv6 literals into IPv4 ones, so ask for IPv6 explicitly
    private static byte[] ipv6Bytes(String literal) throws UnknownHostException {
        InetAddress parsed = InetAddress.getByName(literal);
        if (parsed instanceof Inet4Address) {
            throw new IllegalArgumentException("Expected an IPv6 range, got " + literal);
        }
        return parsed.getAddress();
    }

    private record Range(byte[] prefix, int bits) {

        boolean matches(byte[] address) {
            if (address.length != prefix.length) {
                return false;
            }
            int fullBytes = bits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != prefix[i]) {
                    return false;
                }
            }
            int rest = bits % 8;
            if (rest == 0) {
                return true;
            }
            int mask = (0xff << (8 - rest)) & 0xff;
            return (address[fullBytes] & mask) == (prefix[fullBytes] & mask);
        }
    }
}
