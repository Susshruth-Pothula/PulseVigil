package io.github.susshruthpothula.pulsevigil.status;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PublicSettingsController {

    private final PublicSettings settings;

    public PublicSettingsController(@Value("${pulsevigil.public-read.enabled:false}") boolean publicRead,
                                    ContactSettings contact) {
        this.settings = new PublicSettings(publicRead, new PublicSettings.Contact(contact.email(), contact.linkedin()));
    }

    @GetMapping("/api/public/settings")
    public PublicSettings settings() {
        return settings;
    }

    public record PublicSettings(boolean publicRead, Contact contact) {

        public record Contact(String email, String linkedin) {
        }
    }
}
