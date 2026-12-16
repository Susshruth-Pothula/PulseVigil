package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CheckResultRangeTest {

    private static final Instant FROM = Instant.parse("2026-11-21T12:00:00Z");
    private static final List<String> REGIONS = List.of("eu-test", "us-test", "ap-test");

    @Autowired
    private CheckResultService service;

    @Autowired
    private CheckResultRepository results;

    @Autowired
    private MonitorRepository monitors;

    private Monitor monitor;
    private Monitor other;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 30, 5000, null, true));
        other = monitors.save(new Monitor("Other", MonitorType.HTTP, "https://example.org", 30, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        monitors.deleteById(monitor.getId());
        monitors.deleteById(other.getId());
    }

    @Test
    void pagesReturnEveryResultOnceOldestFirstEvenWhenAPageEndsInsideATie() {
        int timestamps = 834;
        List<CheckResult> saved = new ArrayList<>();
        for (int i = 0; i < timestamps; i++) {
            for (String region : REGIONS) {
                saved.add(new CheckResult(monitor.getId(), region, FROM.plusSeconds(20L * i), CheckStatus.UP,
                        saved.size(), 200, null));
            }
        }
        results.saveAll(saved);
        results.save(new CheckResult(other.getId(), "eu-test", FROM.plusSeconds(1), CheckStatus.DOWN, 1, null, "x"));
        Instant to = FROM.plus(Duration.ofHours(6));

        List<CheckResultResponse> all = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        String cursor = null;
        do {
            ResultRangeResponse page = service.range(monitor.getId(), FROM, to, cursor);
            assertThat(page.from()).isEqualTo(FROM);
            assertThat(page.to()).isEqualTo(to);
            pageSizes.add(page.results().size());
            all.addAll(page.results());
            cursor = page.nextCursor();
        } while (cursor != null);

        assertThat(saved).hasSize(2502);
        assertThat(pageSizes).containsExactly(1000, 1000, 502);
        List<Integer> expected = saved.stream()
                .sorted(Comparator.comparing(CheckResult::getCheckedAt)
                        .thenComparing(result -> result.getResultId().toString()))
                .map(CheckResult::getResponseTimeMs)
                .toList();
        assertThat(all).extracting(CheckResultResponse::responseTimeMs).containsExactlyElementsOf(expected);
    }

    @Test
    void fromIsIncludedAndToIsNot() {
        save(FROM.minusMillis(1), 1);
        save(FROM, 2);
        save(FROM.plusSeconds(60).minusMillis(1), 3);
        save(FROM.plusSeconds(60), 4);

        ResultRangeResponse page = service.range(monitor.getId(), FROM, FROM.plusSeconds(60), null);

        assertThat(page.results()).extracting(CheckResultResponse::responseTimeMs).containsExactly(2, 3);
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void anEmptyRangeIsFine() {
        ResultRangeResponse page = service.range(monitor.getId(), FROM, FROM.plusSeconds(60), null);

        assertThat(page.results()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void fromMustBeBeforeTo() {
        assertThatThrownBy(() -> service.range(monitor.getId(), FROM, FROM, null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.range(monitor.getId(), FROM, FROM.minusSeconds(1), null))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void theRangeIsAtMostSixHours() {
        Instant sixHours = FROM.plus(Duration.ofHours(6));

        assertThat(service.range(monitor.getId(), FROM, sixHours, null).results()).isEmpty();
        assertThatThrownBy(() -> service.range(monitor.getId(), FROM, sixHours.plusMillis(1), null))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void aBrokenCursorIsABadRequest() {
        Instant to = FROM.plusSeconds(60);
        for (String cursor : List.of("not base64!", encode("no-colon"), encode("x:" + UUID.randomUUID()),
                encode("1:not-a-uuid"), encode("99999999999999999999:" + UUID.randomUUID()))) {
            assertThatThrownBy(() -> service.range(monitor.getId(), FROM, to, cursor))
                    .as(cursor)
                    .isInstanceOf(BadRequestException.class);
        }
    }

    @Test
    void unknownMonitorIsNotFound() {
        assertThatThrownBy(() -> service.range(Long.MAX_VALUE, FROM, FROM.plusSeconds(60), null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void theLatestEndpointIsUnchanged() {
        save(FROM, 1);
        save(FROM.plusSeconds(60), 2);

        assertThat(service.latest(monitor.getId(), 50)).extracting(CheckResultResponse::responseTimeMs)
                .containsExactly(2, 1);
    }

    private void save(Instant at, int responseTimeMs) {
        results.save(new CheckResult(monitor.getId(), "eu-test", at, CheckStatus.UP, responseTimeMs, 200, null));
    }

    private static String encode(String raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }
}
