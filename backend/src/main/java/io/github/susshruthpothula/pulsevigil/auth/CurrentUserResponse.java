package io.github.susshruthpothula.pulsevigil.auth;

import java.util.List;

public record CurrentUserResponse(String username, List<String> roles) {
}
