package io.github.susshruthpothula.pulsevigil.auth;

// Same message for a wrong password and an unknown username, so the response
// doesn't tell anyone which usernames exist.
public class InvalidLoginException extends RuntimeException {

    public InvalidLoginException() {
        super("Invalid username or password");
    }
}
