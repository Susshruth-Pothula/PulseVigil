package io.github.susshruthpothula.pulsevigil.auth;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AuthService {

    static final int MAX_PASSWORD_BYTES = 72;

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokens;
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, TokenService tokens) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.tokens = tokens;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    public LoginResponse login(LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new InvalidLoginException();
        }

        Optional<User> user = users.findByUsername(User.normalize(request.username()));
        if (user.isEmpty()) {
            passwordEncoder.matches(request.password(), dummyHash);
            throw new InvalidLoginException();
        }
        if (!passwordEncoder.matches(request.password(), user.get().getPasswordHash())) {
            throw new InvalidLoginException();
        }

        TokenService.IssuedToken token = tokens.issue(user.get().getUsername(), user.get().getRole());
        return new LoginResponse(token.value(), "Bearer", token.expiresAt());
    }
}
