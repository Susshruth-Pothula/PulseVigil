package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.UUID;

record ResultCursor(Instant checkedAt, UUID id) {

    static ResultCursor after(CheckResult result) {
        return new ResultCursor(result.getCheckedAt(), result.getResultId());
    }

    String encode() {
        long micros = ChronoUnit.MICROS.between(Instant.EPOCH, checkedAt);
        String raw = micros + ":" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static ResultCursor decode(String cursor) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int colon = raw.indexOf(':');
            Instant checkedAt = Instant.EPOCH.plus(Long.parseLong(raw.substring(0, colon)), ChronoUnit.MICROS);
            return new ResultCursor(checkedAt, UUID.fromString(raw.substring(colon + 1)));
        } catch (IllegalArgumentException | IndexOutOfBoundsException | ArithmeticException | DateTimeException e) {
            throw new BadRequestException("cursor is not valid");
        }
    }
}
