package io.github.susshruthpothula.pulsevigil.check;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CheckErrors {

    static final String HTTP_PREFIX = "HTTP ";
    static final String TIMED_OUT = "Timed out";
    static final String DNS_FAILED = "DNS lookup failed";
    static final String TLS_FAILED = "TLS handshake failed";
    static final String CERTIFICATE_EXPIRED = "Certificate expired";
    static final String CERTIFICATE_EXPIRING = "Certificate expires soon";
    static final String CONNECTION_FAILED = "Connection failed";
    static final String INVALID_TARGET = "Invalid target";
    static final String CHECK_FAILED = "Check failed";

    private static final Pattern HTTP_STATUS = Pattern.compile("^(?:Got|Expected \\d{3} but got) (\\d{3})$");
    private static final Pattern TIMEOUT = Pattern.compile("^Timed out after \\d+ ms$");

    private CheckErrors() {
    }

    public static String forGuests(String error, Integer statusCode) {
        if (error == null) {
            return null;
        }
        Matcher http = HTTP_STATUS.matcher(error);
        if (http.matches()) {
            return HTTP_PREFIX + http.group(1);
        }
        if (TIMEOUT.matcher(error).matches()) {
            return TIMED_OUT;
        }
        if (startsWithAny(error, "Unknown host: ", "No such domain: ", "No A or AAAA records for ", "DNS error: ")) {
            return DNS_FAILED;
        }
        if (startsWithAny(error, "Invalid URL: ", "Invalid target", "Invalid hostname: ")) {
            return INVALID_TARGET;
        }
        if (error.startsWith("TLS handshake failed")) {
            return TLS_FAILED;
        }
        if (error.startsWith("Certificate expired on ")) {
            return CERTIFICATE_EXPIRED;
        }
        if (error.startsWith("Certificate expires in ")) {
            return CERTIFICATE_EXPIRING;
        }
        String lower = error.toLowerCase(Locale.ROOT);
        if (lower.contains("timed out")) {
            return TIMED_OUT;
        }
        if (lower.contains("connection refused") || lower.contains("connection reset")
                || lower.contains("no route to host") || lower.contains("network is unreachable")
                || lower.contains("connectexception") || lower.contains("closed connection")) {
            return CONNECTION_FAILED;
        }
        if (statusCode != null && statusCode >= 100 && statusCode <= 599) {
            return HTTP_PREFIX + statusCode;
        }
        return CHECK_FAILED;
    }

    private static boolean startsWithAny(String error, String... prefixes) {
        for (String prefix : prefixes) {
            if (error.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}
