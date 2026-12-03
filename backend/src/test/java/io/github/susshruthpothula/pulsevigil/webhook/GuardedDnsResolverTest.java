package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

class GuardedDnsResolverTest {

    @Test
    void allowedAnswerIsPassedOnAsItIs() throws Exception {
        FakeDns dns = new FakeDns().answer("hooks.test", "8.8.8.8", "8.8.4.4");

        InetAddress[] addresses = new GuardedDnsResolver(dns, false).resolve("hooks.test");

        assertThat(addresses).extracting(InetAddress::getHostAddress).containsExactly("8.8.8.8", "8.8.4.4");
        assertThat(dns.lookups).containsExactly("hooks.test");
    }

    @Test
    void oneBadAddressRefusesTheWholeHost() {
        FakeDns dns = new FakeDns().answer("hooks.test", "8.8.8.8", "169.254.169.254");

        assertThatThrownBy(() -> new GuardedDnsResolver(dns, true).resolve("hooks.test"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class)
                .hasMessageContaining("169.254.169.254");
    }

    @Test
    void privateAnswerNeedsTheOptIn() throws Exception {
        FakeDns dns = new FakeDns().answer("intranet.test", "10.0.0.5");

        assertThatThrownBy(() -> new GuardedDnsResolver(dns, false).resolve("intranet.test"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThat(new GuardedDnsResolver(dns, true).resolve("intranet.test"))
                .extracting(InetAddress::getHostAddress).containsExactly("10.0.0.5");
    }

    @Test
    void ipLiteralsAreCheckedToo() {
        FakeDns dns = new FakeDns();

        assertThatThrownBy(() -> new GuardedDnsResolver(dns, true).resolve("169.254.169.254"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
        assertThatThrownBy(() -> new GuardedDnsResolver(dns, false).resolve("127.0.0.1"))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
    }

    @Test
    void resolveWithPortUsesTheSameCheck() throws Exception {
        FakeDns dns = new FakeDns().answer("hooks.test", "8.8.8.8").answer("bad.test", "fe80::1");
        GuardedDnsResolver resolver = new GuardedDnsResolver(dns, true);

        assertThat(resolver.resolve("hooks.test", 443)).containsExactly(
                new InetSocketAddress(InetAddress.getByName("8.8.8.8"), 443));
        assertThatThrownBy(() -> resolver.resolve("bad.test", 443))
                .isInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
    }

    @Test
    void unknownHostStaysUnknown() {
        assertThatThrownBy(() -> new GuardedDnsResolver(new FakeDns(), true).resolve("nowhere.test"))
                .isInstanceOf(UnknownHostException.class)
                .isNotInstanceOf(GuardedDnsResolver.BlockedAddressException.class);
    }

    @Test
    void noReverseLookups() {
        FakeDns dns = new FakeDns();

        assertThat(new GuardedDnsResolver(dns, true).resolveCanonicalHostname("hooks.test")).isEqualTo("hooks.test");
        assertThat(dns.lookups).isEmpty();
    }
}
