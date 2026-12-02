package io.github.susshruthpothula.pulsevigil.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookUrlTest {

    private final WebhookUrl.Validator validator = new WebhookUrl.Validator();

    @ParameterizedTest
    @ValueSource(strings = {
            "https://hooks.example.com/services/abc",
            "http://localhost:9000/alerts",
            "HTTPS://Example.com",
            "http://10.0.0.5:8080/hook?team=ops",
            "http://[::1]:8080/hook",
            " https://example.com "
    })
    void accepts(String url) {
        assertThat(validator.isValid(url, null)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ftp://example.com/file",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "example.com/hook",
            "/relative/path",
            "https://",
            "https://user:pass@example.com/hook",
            "https://token@example.com/hook",
            "https://exa mple.com",
            "not a url"
    })
    void rejects(String url) {
        assertThat(validator.isValid(url, null)).isFalse();
    }

    @Test
    void nullIsLeftToNotBlank() {
        assertThat(validator.isValid(null, null)).isTrue();
    }
}
