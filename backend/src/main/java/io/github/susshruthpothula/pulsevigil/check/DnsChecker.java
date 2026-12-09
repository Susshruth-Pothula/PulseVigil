package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Hashtable;
import javax.naming.Context;
import javax.naming.NameNotFoundException;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DnsChecker implements Checker {

    private final String providerUrl;

    public DnsChecker(@Value("${pulsevigil.checks.dns.server:}") String server) {
        this.providerUrl = server == null || server.isBlank() ? "dns:" : "dns://" + server.strip();
    }

    @Override
    public MonitorType type() {
        return MonitorType.DNS;
    }

    @Override
    public CheckOutcome check(CheckJob job) {
        String host;
        try {
            host = parseTarget(job.target());
        } catch (IllegalArgumentException e) {
            return CheckOutcome.down(0, null, "Invalid hostname: " + job.target());
        }

        long start = System.nanoTime();
        DirContext context = null;
        try {
            context = new InitialDirContext(environment(job.timeoutMs()));
            if (hasRecords(context, host, "A") || hasRecords(context, host, "AAAA")) {
                return CheckOutcome.up(elapsedMs(start), null);
            }
            return CheckOutcome.down(elapsedMs(start), null, "No A or AAAA records for " + host);
        } catch (NameNotFoundException e) {
            return CheckOutcome.down(elapsedMs(start), null, "No such domain: " + host);
        } catch (NamingException e) {
            if (e.getRootCause() instanceof SocketTimeoutException) {
                return CheckOutcome.down(elapsedMs(start), null, "Timed out after " + job.timeoutMs() + " ms");
            }
            return CheckOutcome.down(elapsedMs(start), null, "DNS error: " + describe(e));
        } finally {
            close(context);
        }
    }

    static String parseTarget(String target) {
        String host = target.contains("://") ? URI.create(target).getHost() : target.strip();
        if (host == null || host.isEmpty() || !host.matches("[A-Za-z0-9.-]+")) {
            throw new IllegalArgumentException("Not a hostname: " + target);
        }
        return host;
    }

    private Hashtable<String, String> environment(int timeoutMs) {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
        env.put(Context.PROVIDER_URL, providerUrl);
        env.put("com.sun.jndi.dns.timeout.initial", String.valueOf(timeoutMs));
        env.put("com.sun.jndi.dns.timeout.retries", "1");
        return env;
    }

    private static boolean hasRecords(DirContext context, String host, String type) throws NamingException {
        Attribute records = context.getAttributes(host, new String[] {type}).get(type);
        return records != null && records.size() > 0;
    }

    private static String describe(NamingException e) {
        String explanation = e.getExplanation();
        return explanation == null || explanation.isBlank() ? e.getClass().getSimpleName() : explanation;
    }

    private static void close(DirContext context) {
        if (context != null) {
            try {
                context.close();
            } catch (NamingException ignored) {
            }
        }
    }

    private static int elapsedMs(long start) {
        return (int) ((System.nanoTime() - start) / 1_000_000);
    }
}
