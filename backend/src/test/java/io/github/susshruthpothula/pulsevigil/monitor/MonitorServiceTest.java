package io.github.susshruthpothula.pulsevigil.monitor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.susshruthpothula.pulsevigil.common.NotFoundException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MonitorServiceTest {

    private MonitorRepository repository;
    private MonitorService service;

    @BeforeEach
    void setUp() {
        repository = mock(MonitorRepository.class);
        service = new MonitorService(repository);
        when(repository.save(any(Monitor.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(repository.saveAndFlush(any(Monitor.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createAppliesDefaultsAndTrimsInput() {
        MonitorRequest request = new MonitorRequest(
                "  Example  ", MonitorType.HTTP, " https://example.com ", null, null, 200, null);

        MonitorResponse response = service.create(request);

        assertThat(response.name()).isEqualTo("Example");
        assertThat(response.target()).isEqualTo("https://example.com");
        assertThat(response.intervalSeconds()).isEqualTo(MonitorRequest.DEFAULT_INTERVAL_SECONDS);
        assertThat(response.timeoutMs()).isEqualTo(MonitorRequest.DEFAULT_TIMEOUT_MS);
        assertThat(response.enabled()).isTrue();
    }

    @Test
    void updateChangesExistingMonitor() {
        Monitor existing = new Monitor("Old", MonitorType.HTTP, "https://old.example", 60, 5000, 200, true);
        when(repository.findById(1L)).thenReturn(Optional.of(existing));

        MonitorResponse response = service.update(1L,
                new MonitorRequest("New", MonitorType.TCP, "example.com:443", 120, 2000, null, false));

        assertThat(response.name()).isEqualTo("New");
        assertThat(response.type()).isEqualTo(MonitorType.TCP);
        assertThat(response.intervalSeconds()).isEqualTo(120);
        assertThat(response.enabled()).isFalse();
    }

    @Test
    void missingMonitorThrowsNotFound() {
        when(repository.findById(42L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(42L))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining("42");
        assertThatThrownBy(() -> service.delete(42L)).isInstanceOf(NotFoundException.class);
        verify(repository, never()).delete(any());
    }
}
