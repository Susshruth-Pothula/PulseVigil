package io.github.susshruthpothula.pulsevigil.webhook;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.hc.client5.http.DnsResolver;

/**
 * A DNS server we control: answers come from a map, and every lookup is recorded.
 * A name can have a queue of answers, one per lookup, to act like DNS rebinding.
 */
class FakeDns implements DnsResolver {

    private final Map<String, Deque<InetAddress[]>> answers = new HashMap<>();
    final List<String> lookups = new CopyOnWriteArrayList<>();

    /** Every later lookup of {@code host} gets the next answer; the last one repeats. */
    FakeDns answer(String host, String... addresses) {
        try {
            InetAddress[] parsed = new InetAddress[addresses.length];
            for (int i = 0; i < addresses.length; i++) {
                // literals only, so no real lookup
                parsed[i] = InetAddress.getByName(addresses[i]);
            }
            answers.computeIfAbsent(host, h -> new ArrayDeque<>()).add(parsed);
            return this;
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException(e);
        }
    }

    @Override
    public synchronized InetAddress[] resolve(String host) throws UnknownHostException {
        lookups.add(host);
        Deque<InetAddress[]> queue = answers.get(host);
        if (queue == null || queue.isEmpty()) {
            // IP literals answer themselves, like the real resolver
            if (host.matches("[0-9.]+") || host.contains(":")) {
                return new InetAddress[] {InetAddress.getByName(host)};
            }
            throw new UnknownHostException(host);
        }
        return queue.size() > 1 ? queue.poll() : queue.peek();
    }

    @Override
    public String resolveCanonicalHostname(String host) {
        return host;
    }
}
