package io.github.susshruthpothula.pulsevigil.status;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ContactSettings {

    static final int MAX_EMAIL_LENGTH = 254;
    static final int MAX_URL_LENGTH = 200;

    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+$");

    private final String email;
    private final String linkedin;

    public ContactSettings(@Value("${pulsevigil.contact.email:}") String email,
                           @Value("${pulsevigil.contact.linkedin:}") String linkedin) {
        this.email = checkEmail(email);
        this.linkedin = checkLinkedin(linkedin);
    }

    static String checkEmail(String value) {
        String email = blankToNull(value);
        if (email == null) {
            return null;
        }
        if (email.length() > MAX_EMAIL_LENGTH || !EMAIL.matcher(email).matches()) {
            throw new IllegalStateException("CONTACT_EMAIL is not a valid email address");
        }
        return email;
    }

    static String checkLinkedin(String value) {
        String url = blankToNull(value);
        if (url == null) {
            return null;
        }
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("CONTACT_LINKEDIN is not a valid link");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean linkedinHost = host.equals("linkedin.com") || host.endsWith(".linkedin.com");
        if (url.length() > MAX_URL_LENGTH || !"https".equalsIgnoreCase(uri.getScheme()) || !linkedinHost
                || uri.getRawUserInfo() != null || uri.getPort() != -1) {
            throw new IllegalStateException("CONTACT_LINKEDIN must be an https link to linkedin.com");
        }
        return url;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public String email() {
        return email;
    }

    public String linkedin() {
        return linkedin;
    }
}
