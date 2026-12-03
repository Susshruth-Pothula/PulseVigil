package io.github.susshruthpothula.pulsevigil.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.common.BadRequestException;
import io.github.susshruthpothula.pulsevigil.common.ConflictException;
import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import io.github.susshruthpothula.pulsevigil.maintenance.MaintenanceWindow.Status;
import io.github.susshruthpothula.pulsevigil.monitor.Monitor;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorRepository;
import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class MaintenanceWindowServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-04T20:00:00Z");
    private static final Instant START = NOW.plus(Duration.ofHours(2));
    private static final Instant END = START.plus(Duration.ofMinutes(90));
    // monitors 1, 2 and 3 exist
    private static final Set<Long> EXISTING = Set.of(1L, 2L, 3L);

    private MaintenanceWindowRepository windows;
    private MaintenanceWindowService service;

    @BeforeEach
    void setUp() {
        windows = mock(MaintenanceWindowRepository.class);
        MonitorRepository monitors = mock(MonitorRepository.class);
        service = new MaintenanceWindowService(windows, monitors);
        when(windows.save(any(MaintenanceWindow.class))).thenAnswer(invocation -> withId(invocation.getArgument(0)));
        when(windows.saveAndFlush(any(MaintenanceWindow.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(monitors.findAllById(anyIterable())).thenAnswer(invocation -> {
            List<Monitor> found = new ArrayList<>();
            for (Object id : (Iterable<?>) invocation.getArgument(0)) {
                if (EXISTING.contains((Long) id)) {
                    Monitor monitor = new Monitor("m" + id, MonitorType.HTTP, "https://example.com", 60, 5000, null,
                            true);
                    ReflectionTestUtils.setField(monitor, "id", id);
                    found.add(monitor);
                }
            }
            return found;
        });
    }

    @Test
    void createSavesTheWindowAndWhoAddedIt() {
        MaintenanceWindowResponse created = service.create(request("  Database upgrade  ", START, END, 2L, 1L, 2L),
                "admin", NOW);

        assertThat(created.title()).isEqualTo("Database upgrade");
        assertThat(created.startsAt()).isEqualTo(START);
        assertThat(created.endsAt()).isEqualTo(END);
        // duplicates dropped, sorted in the response
        assertThat(created.monitorIds()).containsExactly(1L, 2L);
        assertThat(created.createdBy()).isEqualTo("admin");
        assertThat(created.status()).isEqualTo(Status.UPCOMING);
    }

    @Test
    void startingNowIsAllowedAndActiveRightAway() {
        assertThat(service.create(request("Now", NOW, END, 1L), "admin", NOW).status()).isEqualTo(Status.ACTIVE);
    }

    @Test
    void endMustBeAfterStart() {
        assertBadRequest(() -> service.create(request("x", START, START, 1L), "admin", NOW), "endsAt must be after");
        assertBadRequest(() -> service.create(request("x", END, START, 1L), "admin", NOW), "endsAt must be after");
    }

    @Test
    void startCanBeAtMostFiveMinutesInThePast() {
        Instant fiveMinutesAgo = NOW.minus(Duration.ofMinutes(5));

        assertThat(service.create(request("x", fiveMinutesAgo, END, 1L), "admin", NOW).startsAt())
                .isEqualTo(fiveMinutesAgo);
        assertBadRequest(() -> service.create(request("x", fiveMinutesAgo.minusSeconds(1), END, 1L), "admin", NOW),
                "at most 5 minutes in the past");
    }

    @Test
    void windowCanBeAtMostSevenDaysLong() {
        Instant sevenDays = START.plus(Duration.ofDays(7));

        assertThat(service.create(request("x", START, sevenDays, 1L), "admin", NOW).endsAt()).isEqualTo(sevenDays);
        assertBadRequest(() -> service.create(request("x", START, sevenDays.plusSeconds(1), 1L), "admin", NOW),
                "at most 7 days long");
    }

    @Test
    void unknownMonitorsAreNamed() {
        assertBadRequest(() -> service.create(request("x", START, END, 1L, 9L, 2L, 8L), "admin", NOW),
                "Unknown monitors: 9, 8");
        verify(windows, never()).save(any());
    }

    @Test
    void upcomingWindowCanBeChanged() {
        MaintenanceWindow window = existing(START, END);

        MaintenanceWindowResponse updated = service.update(5L, request("Longer", START, END.plusSeconds(1800), 3L),
                NOW);

        assertThat(updated.title()).isEqualTo("Longer");
        assertThat(updated.endsAt()).isEqualTo(END.plusSeconds(1800));
        assertThat(updated.monitorIds()).containsExactly(3L);
        verify(windows).saveAndFlush(window);
    }

    @Test
    void changesAreCheckedLikeANewWindow() {
        existing(START, END);

        assertBadRequest(() -> service.update(5L, request("x", NOW.minus(Duration.ofMinutes(6)), END, 1L), NOW),
                "in the past");
        assertBadRequest(() -> service.update(5L, request("x", START, START.plus(Duration.ofDays(8)), 1L), NOW),
                "7 days");
        assertBadRequest(() -> service.update(5L, request("x", START, END, 1L, 42L), NOW), "Unknown monitors: 42");
        assertBadRequest(() -> service.update(5L, request("x", END, START, 1L), NOW), "endsAt must be after");
        verify(windows, never()).saveAndFlush(any());
    }

    // the time checked is when the request is handled: the window started since the page was loaded
    @Test
    void activeWindowCantBeChangedOrDeleted() {
        existing(NOW, END);

        assertConflict(() -> service.update(5L, request("x", START, END, 1L), NOW), "already started");
        assertConflict(() -> service.delete(5L, NOW), "already started");
        verify(windows, never()).saveAndFlush(any());
        verify(windows, never()).delete(any());
    }

    @Test
    void endedWindowCantBeChangedOrDeleted() {
        existing(NOW.minus(Duration.ofHours(2)), NOW);

        assertConflict(() -> service.update(5L, request("x", START, END, 1L), NOW), "has ended");
        assertConflict(() -> service.delete(5L, NOW), "has ended");
        verify(windows, never()).delete(any());
    }

    @Test
    void upcomingWindowCanBeDeleted() {
        MaintenanceWindow window = existing(START, END);

        service.delete(5L, NOW);

        verify(windows).delete(window);
    }

    @Test
    void endingAnActiveWindowSetsItsEndToNow() {
        existing(NOW.minus(Duration.ofMinutes(30)), END);

        MaintenanceWindowResponse ended = service.end(5L, "admin", NOW);

        assertThat(ended.endsAt()).isEqualTo(NOW);
        assertThat(ended.status()).isEqualTo(Status.ENDED);
        assertThat(ended.startsAt()).isEqualTo(NOW.minus(Duration.ofMinutes(30)));
        verify(windows).saveAndFlush(any());
        verify(windows, never()).delete(any());
    }

    @Test
    void endingAgainReturnsTheWindowUnchanged() {
        existing(NOW.minus(Duration.ofMinutes(30)), END);
        service.end(5L, "admin", NOW);

        MaintenanceWindowResponse again = service.end(5L, "admin", NOW.plusSeconds(10));

        assertThat(again.endsAt()).isEqualTo(NOW);
        assertThat(again.status()).isEqualTo(Status.ENDED);
        // saved once, by the first call
        verify(windows, times(1)).saveAndFlush(any());
    }

    @Test
    void endingAWindowThatAlreadyEndedByItselfChangesNothing() {
        Instant over = NOW.minus(Duration.ofMinutes(10));
        existing(NOW.minus(Duration.ofHours(1)), over);

        assertThat(service.end(5L, "admin", NOW).endsAt()).isEqualTo(over);
        verify(windows, never()).saveAndFlush(any());
    }

    @Test
    void upcomingWindowCantBeEnded() {
        existing(START, END);

        assertConflict(() -> service.end(5L, "admin", NOW), "hasn't started yet");
        verify(windows, never()).saveAndFlush(any());
    }

    @Test
    void missingWindowIsNotFound() {
        when(windows.findById(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(42L, NOW))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("42");
        assertThatThrownBy(() -> service.end(42L, "admin", NOW)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(42L, NOW)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void listAsksForTheRightWindowsAndCapsTheLimit() {
        service.list(MaintenanceWindowService.StatusFilter.ACTIVE, 10_000, NOW);
        service.list(MaintenanceWindowService.StatusFilter.UPCOMING, 0, NOW);

        verify(windows).findActive(NOW, PageRequest.of(0, 500));
        verify(windows).findUpcoming(NOW, PageRequest.of(0, 1));
    }

    private MaintenanceWindow existing(Instant startsAt, Instant endsAt) {
        MaintenanceWindow window = new MaintenanceWindow("Upgrade", startsAt, endsAt, List.of(1L), "admin");
        ReflectionTestUtils.setField(window, "id", 5L);
        when(windows.findById(5L)).thenReturn(Optional.of(window));
        return window;
    }

    private static MaintenanceWindow withId(MaintenanceWindow window) {
        ReflectionTestUtils.setField(window, "id", 5L);
        return window;
    }

    private static MaintenanceWindowRequest request(String title, Instant startsAt, Instant endsAt,
                                                    Long... monitorIds) {
        return new MaintenanceWindowRequest(title, startsAt, endsAt, List.of(monitorIds));
    }

    private static void assertBadRequest(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(BadRequestException.class).hasMessageContaining(message);
    }

    private static void assertConflict(ThrowingCallable call, String message) {
        assertThatThrownBy(call).isInstanceOf(ConflictException.class).hasMessageContaining(message);
    }
}
