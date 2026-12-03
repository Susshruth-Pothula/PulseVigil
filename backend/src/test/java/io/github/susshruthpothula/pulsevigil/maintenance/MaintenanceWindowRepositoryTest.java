package io.github.susshruthpothula.pulsevigil.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;

// Runs against the same local Postgres as the other @SpringBootTest tests.
@SpringBootTest
class MaintenanceWindowRepositoryTest {

    // far in the past, so windows in a local dev database don't count here
    private static final Instant START = Instant.parse("2000-01-01T22:00:00Z");
    private static final Instant END = Instant.parse("2000-01-01T23:30:00Z");

    @Autowired
    private MaintenanceWindowRepository windows;

    @Autowired
    private MonitorRepository monitors;

    private Monitor inWindow;
    private Monitor other;
    private final List<MaintenanceWindow> created = new ArrayList<>();

    @BeforeEach
    void setUp() {
        inWindow = monitors.save(new Monitor("In window", MonitorType.HTTP, "https://example.com", 60, 5000, null,
                true));
        other = monitors.save(new Monitor("Other", MonitorType.HTTP, "https://example.org", 60, 5000, null, true));
    }

    @AfterEach
    void tearDown() {
        created.forEach(window -> {
            if (windows.existsById(window.getId())) {
                windows.deleteById(window.getId());
            }
        });
        for (Monitor monitor : List.of(inWindow, other)) {
            if (monitors.existsById(monitor.getId())) {
                monitors.deleteById(monitor.getId());
            }
        }
    }

    @Test
    void savedWindowComesBackTheSame() {
        MaintenanceWindow saved = save(START, END, inWindow, other);

        MaintenanceWindow loaded = windows.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getTitle()).isEqualTo("Upgrade");
        assertThat(loaded.getStartsAt()).isEqualTo(START);
        assertThat(loaded.getEndsAt()).isEqualTo(END);
        assertThat(loaded.getCreatedBy()).isEqualTo("admin");
        assertThat(loaded.getMonitorIds()).containsExactlyInAnyOrder(inWindow.getId(), other.getId());
        assertThat(loaded.getCreatedAt()).isEqualTo(saved.getCreatedAt());
    }

    @Test
    void underMaintenanceFromTheStartUpToButNotIncludingTheEnd() {
        save(START, END, inWindow);

        assertThat(windows.isUnderMaintenance(inWindow.getId(), START.minusNanos(1000))).isFalse();
        assertThat(windows.isUnderMaintenance(inWindow.getId(), START)).isTrue();
        assertThat(windows.isUnderMaintenance(inWindow.getId(), END.minusNanos(1000))).isTrue();
        assertThat(windows.isUnderMaintenance(inWindow.getId(), END)).isFalse();
    }

    @Test
    void onlyTheMonitorsInTheWindowAreUnderMaintenance() {
        save(START, END, inWindow);

        assertThat(windows.isUnderMaintenance(other.getId(), START)).isFalse();
        assertThat(windows.findMonitorIdsUnderMaintenance(START)).containsExactly(inWindow.getId());
    }

    @Test
    void theMonitorListGetsEachMonitorOnceAndKeepsTheSameEdges() {
        save(START, END, inWindow, other);
        // overlapping, inWindow is in both
        save(START.plusSeconds(600), END.plusSeconds(600), inWindow);

        assertThat(windows.findMonitorIdsUnderMaintenance(START.minusNanos(1000))).isEmpty();
        assertThat(windows.findMonitorIdsUnderMaintenance(START.plusSeconds(900)))
                .containsExactlyInAnyOrder(inWindow.getId(), other.getId());
        // the first window ended, the second hasn't
        assertThat(windows.findMonitorIdsUnderMaintenance(END)).containsExactly(inWindow.getId());
        assertThat(windows.findMonitorIdsUnderMaintenance(END.plusSeconds(600))).isEmpty();
    }

    @Test
    void anEmptyWindowCoversNothing() {
        save(START, START, inWindow);

        assertThat(windows.isUnderMaintenance(inWindow.getId(), START)).isFalse();
    }

    @Test
    void listsUseTheSameEdges() {
        MaintenanceWindow window = save(START, END, inWindow);
        PageRequest page = PageRequest.of(0, 500);

        assertThat(ids(windows.findUpcoming(START.minusNanos(1000), page))).contains(window.getId());
        assertThat(ids(windows.findActive(START.minusNanos(1000), page))).doesNotContain(window.getId());

        assertThat(ids(windows.findUpcoming(START, page))).doesNotContain(window.getId());
        assertThat(ids(windows.findActive(START, page))).contains(window.getId());
        assertThat(ids(windows.findEnded(START, page))).doesNotContain(window.getId());

        assertThat(ids(windows.findActive(END, page))).doesNotContain(window.getId());
        assertThat(ids(windows.findEnded(END, page))).contains(window.getId());
    }

    @Test
    void listsAreNewestFirst() {
        MaintenanceWindow earlier = save(START, END, inWindow);
        MaintenanceWindow later = save(START.plusSeconds(60), END, inWindow);

        assertThat(ids(windows.findActive(START.plusSeconds(120), PageRequest.of(0, 500))))
                .containsSubsequence(later.getId(), earlier.getId());
    }

    @Test
    void deletingAMonitorTakesItOutOfItsWindows() {
        MaintenanceWindow window = save(START, END, inWindow, other);

        monitors.deleteById(other.getId());

        assertThat(windows.findById(window.getId()).orElseThrow().getMonitorIds()).containsExactly(inWindow.getId());
    }

    @Test
    void endBeforeStartIsRejected() {
        assertThatThrownBy(() -> save(END, START, inWindow)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void anUnknownMonitorIsRejected() {
        MaintenanceWindow window = new MaintenanceWindow("Upgrade", START, END, List.of(Long.MAX_VALUE), "admin");

        assertThatThrownBy(() -> windows.saveAndFlush(window)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static List<Long> ids(List<MaintenanceWindow> found) {
        return found.stream().map(MaintenanceWindow::getId).toList();
    }

    private MaintenanceWindow save(Instant startsAt, Instant endsAt, Monitor... in) {
        List<Long> ids = Arrays.stream(in).map(Monitor::getId).toList();
        MaintenanceWindow saved = windows.saveAndFlush(new MaintenanceWindow("Upgrade", startsAt, endsAt, ids,
                "admin"));
        created.add(saved);
        return saved;
    }
}
