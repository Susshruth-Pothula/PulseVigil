package io.github.susshruthpothula.pulsevigil.webhook;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;

/**
 * Looks up a webhook's host and checks every address before the HTTP client may connect.
 * The client connects to the addresses returned here and doesn't look the host up again, so a DNS answer
 * that changes between "check" and "connect" (DNS rebinding) can't send the request somewhere else.
 *
 * <p>If any address of a host is not allowed, the whole host is refused, not just that address.
 */
final class GuardedDnsResolver implements DnsResolver {

    private final DnsResolver delegate;
    private final boolean allowPrivate;

    GuardedDnsResolver(boolean allowPrivate) {
        this(SystemDefaultDnsResolver.INSTANCE, allowPrivate);
    }

    GuardedDnsResolver(DnsResolver delegate, boolean allowPrivate) {
        this.delegate = delegate;
        this.allowPrivate = allowPrivate;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses = delegate.resolve(host);
        if (addresses == null || addresses.length == 0) {
            throw new UnknownHostException(host);
        }
        for (InetAddress address : addresses) {
            if (!WebhookAddressPolicy.isAllowed(address, allowPrivate)) {
                throw new BlockedAddressException(host, address);
            }
        }
        return addresses;
    }

    @Override
    public List<InetSocketAddress> resolve(String host, int port) throws UnknownHostException {
        return Arrays.stream(resolve(host)).map(address -> new InetSocketAddress(address, port)).toList();
    }

    // no reverse lookups, the name we were given is the name we use
    @Override
    public String resolveCanonicalHostname(String host) {
        return host;
    }

    static final class BlockedAddressException extends UnknownHostException {

        BlockedAddressException(String host, InetAddress address) {
            super(host + " resolves to " + address.getHostAddress() + ", which webhooks may not be sent to");
        }
    }
}
