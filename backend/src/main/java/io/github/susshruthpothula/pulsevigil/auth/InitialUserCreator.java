package io.github.susshruthpothula.pulsevigil.auth;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

// There's no sign-up endpoint, so the first user comes from ADMIN_USERNAME / ADMIN_PASSWORD
// when the app starts with an empty users table.
@Component
public class InitialUserCreator implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InitialUserCreator.class);

    static final int MIN_PASSWORD_LENGTH = 8;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final String username;
    private final String password;

    public InitialUserCreator(UserRepository users, PasswordEncoder passwordEncoder,
                              @Value("${pulsevigil.auth.initial-user.username}") String username,
                              @Value("${pulsevigil.auth.initial-user.password:}") String password) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.username = username;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        if (password.isBlank()) {
            log.warn("There are no users yet and ADMIN_PASSWORD is not set, so nobody can log in. "
                    + "Set ADMIN_PASSWORD and restart to create the first user.");
            return;
        }
        if (username.isBlank() || username.strip().length() > 50) {
            throw new IllegalStateException("ADMIN_USERNAME must be 1 to 50 characters");
        }
        if (password.length() < MIN_PASSWORD_LENGTH
                || password.getBytes(StandardCharsets.UTF_8).length > AuthService.MAX_PASSWORD_BYTES) {
            throw new IllegalStateException("ADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH
                    + " characters and at most " + AuthService.MAX_PASSWORD_BYTES + " bytes");
        }

        User user = users.save(new User(username, passwordEncoder.encode(password), Role.ADMIN));
        log.info("Created the first user '{}' as {}", user.getUsername(), user.getRole());
    }
}
