package io.github.susshruthpothula.pulsevigil.auth;

import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import java.util.List;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class UserService {

    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    static final String UNIQUE_USERNAME = "uq_users_username";

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    public UserResponse create(String createdBy, CreateUserRequest request) {
        String username = User.normalize(request.username());
        if (users.existsByUsername(username)) {
            throw taken(username);
        }

        User user;
        try {
            user = users.saveAndFlush(new User(username, passwordEncoder.encode(request.password()),
                    request.roleOrDefault()));
        } catch (DataIntegrityViolationException e) {
            if (isDuplicateUsername(e)) {
                throw taken(username);
            }
            throw e;
        }
        log.info("Created user '{}' as {} (by {})", user.getUsername(), user.getRole(), createdBy);
        return UserResponse.from(user);
    }

    public List<UserResponse> list() {
        return users.findAllByOrderByCreatedAtAscIdAsc().stream().map(UserResponse::from).toList();
    }

    static boolean isDuplicateUsername(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && UNIQUE_USERNAME.equalsIgnoreCase(violation.getConstraintName())) {
                return true;
            }
        }
        return false;
    }

    private static ConflictException taken(String username) {
        return new ConflictException("A user called '" + username + "' already exists");
    }
}
