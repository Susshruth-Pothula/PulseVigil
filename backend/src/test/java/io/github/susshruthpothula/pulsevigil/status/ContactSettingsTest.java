package io.github.susshruthpothula.pulsevigil.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ContactSettingsTest {

    @Test
    void emptyMeansNothingToShow() {
        ContactSettings settings = new ContactSettings("", "  ");

        assertThat(settings.email()).isNull();
        assertThat(settings.linkedin()).isNull();
    }

    @Test
    void validValuesArePassedThrough() {
        ContactSettings settings = new ContactSettings(" someone@example.com ",
                "https://www.linkedin.com/in/someone");

        assertThat(settings.email()).isEqualTo("someone@example.com");
        assertThat(settings.linkedin()).isEqualTo("https://www.linkedin.com/in/someone");
    }

    @Test
    void theBareLinkedinDomainAndOtherSubdomainsAreFine() {
        assertThat(ContactSettings.checkLinkedin("https://linkedin.com/in/someone")).isNotNull();
        assertThat(ContactSettings.checkLinkedin("https://lv.linkedin.com/in/someone")).isNotNull();
        assertThat(ContactSettings.checkLinkedin("HTTPS://WWW.LINKEDIN.COM/in/someone")).isNotNull();
    }

    @Test
    void lookalikeAndUnsafeLinkedinLinksStopStartup() {
        for (String link : new String[] {
                "https://linkedin.com.evil.io/in/someone",
                "https://evil-linkedin.com/in/someone",
                "https://evillinkedin.com/in/someone",
                "https://www.linkedin.com.attacker.net/in/someone",
                "https://linkedin.com@evil.io/in/someone",
                "https://user:pw@www.linkedin.com/in/someone",
                "https://www.linkedin.com:8443/in/someone",
                "http://www.linkedin.com/in/someone",
                "javascript:alert(1)//linkedin.com",
                "//www.linkedin.com/in/someone",
                "www.linkedin.com/in/someone",
                "https://www.linkedin.com./in/someone",
                "https://www.linkedin.com/in/" + "x".repeat(300)}) {
            assertThatThrownBy(() -> ContactSettings.checkLinkedin(link)).as(link)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageNotContaining(link);
        }
    }

    @Test
    void badEmailsStopStartup() {
        for (String email : new String[] {"no-at-sign", "two@@example.com", "spaces in@example.com",
                "someone@localhost", "<script>@example.com", "a@b.c\nBcc: x@y.z"}) {
            assertThatThrownBy(() -> ContactSettings.checkEmail(email)).as(email)
                    .isInstanceOf(IllegalStateException.class);
        }
    }
}
