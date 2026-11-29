package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class CheckResultServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-21T12:00:00Z");
    private static final String REGION = "eu-test";

    @Autowired
    private CheckResultService service;

    @Autowired
    private MonitorRepository monitors;

    private Monitor monitor;

    @BeforeEach
    void setUp() {
        monitor = monitors.save(new Monitor("Example", MonitorType.HTTP, "https://example.com", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        // results go with the monitor through ON DELETE CASCADE
        monitors.deleteById(monitor.getId());
    }

    @Test
    void recordedResultComesBackFromTheEndpointQuery() {
        service.record(job(monitor.getId()), REGION, NOW, CheckOutcome.down(5000, null, "Timed out after 5000 ms"));

        assertThat(service.latest(monitor.getId(), 10)).containsExactly(
                new CheckResultResponse(NOW, REGION, CheckStatus.DOWN, 5000, null, "Timed out after 5000 ms"));
    }

    @Test
    void resultsFromEveryRegionAreReturned() {
        service.record(job(monitor.getId()), "eu-test", NOW, CheckOutcome.up(40, 200));
        service.record(job(monitor.getId()), "us-test", NOW.plusMillis(300), CheckOutcome.down(5000, null, "timeout"));

        assertThat(service.latest(monitor.getId(), 10))
                .extracting(CheckResultResponse::region, CheckResultResponse::status)
                .containsExactly(tuple("us-test", CheckStatus.DOWN), tuple("eu-test", CheckStatus.UP));
    }

    @Test
    void latestIsNewestFirstAndLimited() {
        for (int i = 0; i < 5; i++) {
            service.record(job(monitor.getId()), REGION, NOW.plusSeconds(i * 60L), CheckOutcome.up(100 + i, 200));
        }

        List<CheckResultResponse> latest = service.latest(monitor.getId(), 3);

        assertThat(latest).extracting(CheckResultResponse::responseTimeMs).containsExactly(104, 103, 102);
    }

    @Test
    void limitIsKeptInRange() {
        service.record(job(monitor.getId()), REGION, NOW, CheckOutcome.up(10, 200));
        service.record(job(monitor.getId()), REGION, NOW.plusSeconds(60), CheckOutcome.up(20, 200));

        assertThat(service.latest(monitor.getId(), 0)).hasSize(1);
        assertThat(service.latest(monitor.getId(), 100_000)).hasSize(2);
    }

    @Test
    void longErrorIsCutToFitTheColumn() {
        service.record(job(monitor.getId()), REGION, NOW, CheckOutcome.down(1, null, "x".repeat(2000)));

        assertThat(service.latest(monitor.getId(), 1).getFirst().error())
                .hasSize(CheckResultService.MAX_ERROR_LENGTH);
    }

    @Test
    void resultForDeletedMonitorIsSkipped() {
        Monitor deleted = monitors.save(new Monitor("Gone", MonitorType.TCP, "example.com:443", 60, 5000, null, true));
        monitors.deleteById(deleted.getId());

        service.record(job(deleted.getId()), REGION, Instant.now().truncatedTo(ChronoUnit.MICROS), CheckOutcome.up(1, null));

        assertThatThrownBy(() -> service.latest(deleted.getId(), 10)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void unknownMonitorIsNotFound() {
        assertThatThrownBy(() -> service.latest(Long.MAX_VALUE, 10))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining(String.valueOf(Long.MAX_VALUE));
    }

    private static CheckJob job(long monitorId) {
        return new CheckJob(monitorId, MonitorType.HTTP, "https://example.com", 5000, null, NOW);
    }
}
