package io.github.susshruthpothula.pulsevigil.auth;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ApiKeyService {

    static final String KEY_START = "pv_";
    static final int RANDOM_BYTES = 32;
    // "pv_" plus 8 characters, enough to tell keys apart in a list
    static final int PREFIX_LENGTH = 11;
    // last_used_at is a rough "is this key still in use" signal, so it doesn't need a write on every request
    static final Duration LAST_USED_INTERVAL = Duration.ofMinutes(1);

    private final ApiKeyRepository keys;
    private final UserRepository users;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Autowired
    public ApiKeyService(ApiKeyRepository keys, UserRepository users) {
        this(keys, users, Clock.systemUTC());
    }

    ApiKeyService(ApiKeyRepository keys, UserRepository users, Clock clock) {
        this.keys = keys;
        this.users = users;
        this.clock = clock;
    }

    @Transactional
    public CreatedApiKeyResponse create(String username, CreateApiKeyRequest request) {
        User owner = users.findByUsername(username)
                .orElseThrow(() -> new NotFoundException("User " + username + " not found"));

        String key = generateKey();
        ApiKey saved = keys.save(new ApiKey(
                owner.getId(),
                request.name().strip(),
                key.substring(0, PREFIX_LENGTH),
                hash(key),
                request.roleOrDefault(),
                clock.instant()));

        return new CreatedApiKeyResponse(saved.getId(), saved.getName(), saved.getRole(), saved.getPrefix(), key,
                saved.getCreatedAt());
    }

    public List<ApiKeyResponse> list() {
        return keys.findAllByOrderByIdAsc().stream().map(ApiKeyResponse::from).toList();
    }

    @Transactional
    public void revoke(long id) {
        ApiKey key = keys.findById(id).orElseThrow(() -> new NotFoundException("API key " + id + " not found"));
        key.revoke(clock.instant());
    }

    // Returns the key only if it exists and hasn't been revoked.
    @Transactional
    public Optional<ApiKey> authenticate(String rawKey) {
        if (rawKey == null || !rawKey.startsWith(KEY_START) || rawKey.length() > 100) {
            return Optional.empty();
        }
        Optional<ApiKey> key = keys.findByKeyHash(hash(rawKey)).filter(ApiKey::isActive);
        key.ifPresent(this::recordUse);
        return key;
    }

    private void recordUse(ApiKey key) {
        Instant now = clock.instant();
        if (key.getLastUsedAt() == null || key.getLastUsedAt().isBefore(now.minus(LAST_USED_INTERVAL))) {
            key.markUsed(now);
        }
    }

    String generateKey() {
        byte[] bytes = new byte[RANDOM_BYTES];
        random.nextBytes(bytes);
        return KEY_START + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    // SHA-256 is enough here: a key is 256 random bits, so unlike a password it can't be guessed,
    // and a fast hash lets us find the key with one indexed lookup.
    static String hash(String key) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
