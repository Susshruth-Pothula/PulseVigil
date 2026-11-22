package io.github.susshruthpothula.pulsevigil.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ApiKeyServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-22T12:00:00Z");

    private final ApiKeyRepository keys = mock(ApiKeyRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ApiKeyService service = serviceAt(NOW);

    @BeforeEach
    void setUp() {
        when(users.findByUsername("admin")).thenReturn(Optional.of(new User("admin", "hash", Role.ADMIN)));
        when(keys.save(any(ApiKey.class))).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void generatedKeysLookRightAndAreDifferent() {
        String first = service.generateKey();
        String second = service.generateKey();

        // "pv_" + 32 random bytes in URL-safe base64 without padding (43 characters)
        assertThat(first).matches("pv_[A-Za-z0-9_-]{43}");
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void hashIsSha256Hex() {
        assertThat(ApiKeyService.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void createStoresOnlyTheHash() {
        CreatedApiKeyResponse created = service.create("admin", new CreateApiKeyRequest(" CI job ", Role.ADMIN));

        ArgumentCaptor<ApiKey> saved = ArgumentCaptor.forClass(ApiKey.class);
        verify(keys).save(saved.capture());
        ApiKey stored = saved.getValue();

        assertThat(stored.getKeyHash()).isEqualTo(ApiKeyService.hash(created.key()));
        assertThat(stored.getKeyHash()).isNotEqualTo(created.key()).doesNotContain(created.key());
        assertThat(stored.getPrefix()).isEqualTo(created.key().substring(0, 11)).startsWith("pv_");
        assertThat(stored.getName()).isEqualTo("CI job");
        assertThat(stored.getRole()).isEqualTo(Role.ADMIN);
        assertThat(stored.getCreatedAt()).isEqualTo(NOW);
        assertThat(created.prefix()).isEqualTo(stored.getPrefix());
    }

    @Test
    void roleDefaultsToViewer() {
        CreatedApiKeyResponse created = service.create("admin", new CreateApiKeyRequest("script", null));

        assertThat(created.role()).isEqualTo(Role.VIEWER);
    }

    @Test
    void correctKeyIsAccepted() {
        ApiKey key = storedKey("pv_the-real-key");

        assertThat(service.authenticate("pv_the-real-key")).contains(key);
    }

    @Test
    void wrongKeyIsRejected() {
        when(keys.findByKeyHash(anyString())).thenReturn(Optional.empty());

        assertThat(service.authenticate("pv_not-a-key")).isEmpty();
    }

    @Test
    void revokedKeyIsRejected() {
        ApiKey key = storedKey("pv_revoked-key");
        key.revoke(NOW.minusSeconds(10));

        assertThat(service.authenticate("pv_revoked-key")).isEmpty();
    }

    @Test
    void somethingThatIsNotAnApiKeyIsRejectedWithoutALookup() {
        assertThat(service.authenticate("eyJhbGciOiJIUzI1NiJ9.not.akey")).isEmpty();
        assertThat(service.authenticate("pv_" + "x".repeat(200))).isEmpty();
        verifyNoInteractions(keys);
    }

    @Test
    void lastUsedIsWrittenAtMostOncePerMinute() {
        ApiKey key = storedKey("pv_used-key");

        serviceAt(NOW).authenticate("pv_used-key");
        assertThat(key.getLastUsedAt()).isEqualTo(NOW);

        serviceAt(NOW.plusSeconds(30)).authenticate("pv_used-key");
        assertThat(key.getLastUsedAt()).isEqualTo(NOW);

        serviceAt(NOW.plusSeconds(61)).authenticate("pv_used-key");
        assertThat(key.getLastUsedAt()).isEqualTo(NOW.plusSeconds(61));
    }

    @Test
    void revokeSetsRevokedAt() {
        ApiKey key = new ApiKey(1L, "old", "pv_abcdefgh", ApiKeyService.hash("pv_old"), Role.VIEWER, NOW);
        when(keys.findById(5L)).thenReturn(Optional.of(key));

        service.revoke(5L);

        assertThat(key.getRevokedAt()).isEqualTo(NOW);
        assertThat(key.isActive()).isFalse();
    }

    private ApiKey storedKey(String rawKey) {
        ApiKey key = new ApiKey(1L, "test", rawKey.substring(0, 11), ApiKeyService.hash(rawKey), Role.VIEWER, NOW);
        when(keys.findByKeyHash(ApiKeyService.hash(rawKey))).thenReturn(Optional.of(key));
        return key;
    }

    private ApiKeyService serviceAt(Instant now) {
        return new ApiKeyService(keys, users, Clock.fixed(now, ZoneOffset.UTC));
    }
}
