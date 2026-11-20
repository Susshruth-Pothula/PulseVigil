package io.github.susshruthpothula.pulsevigil.check;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class CheckRunnerTest {

    @Test
    void usesTheCheckerForTheJobType() {
        CheckRunner runner = new CheckRunner(List.of(
                checker(MonitorType.HTTP, job -> CheckOutcome.up(10, 200)),
                checker(MonitorType.TCP, job -> CheckOutcome.up(5, null))));

        assertThat(runner.run(job(MonitorType.HTTP))).isEqualTo(CheckOutcome.up(10, 200));
        assertThat(runner.run(job(MonitorType.TCP))).isEqualTo(CheckOutcome.up(5, null));
    }

    @Test
    void checkerThatThrowsCountsAsDown() {
        CheckRunner runner = new CheckRunner(List.of(checker(MonitorType.HTTP, job -> {
            throw new IllegalArgumentException("bad target");
        })));

        CheckOutcome outcome = runner.run(job(MonitorType.HTTP));

        assertThat(outcome.status()).isEqualTo(CheckStatus.DOWN);
        assertThat(outcome.error()).isEqualTo("bad target");
        assertThat(outcome.responseTimeMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    void missingCheckerIsAnError() {
        CheckRunner runner = new CheckRunner(List.of());

        assertThatThrownBy(() -> runner.run(job(MonitorType.DNS)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DNS");
    }

    @Test
    void twoCheckersForOneTypeAreRejected() {
        List<Checker> checkers = List.of(
                checker(MonitorType.HTTP, job -> CheckOutcome.up(1, 200)),
                checker(MonitorType.HTTP, job -> CheckOutcome.up(2, 200)));

        assertThatThrownBy(() -> new CheckRunner(checkers))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTP");
    }

    private static CheckJob job(MonitorType type) {
        return new CheckJob(1L, type, "example.com", 5000, null, Instant.parse("2026-11-20T12:00:00Z"));
    }

    private static Checker checker(MonitorType type, Function<CheckJob, CheckOutcome> check) {
        return new Checker() {
            @Override
            public MonitorType type() {
                return type;
            }

            @Override
            public CheckOutcome check(CheckJob job) {
                return check.apply(job);
            }
        };
    }
}
