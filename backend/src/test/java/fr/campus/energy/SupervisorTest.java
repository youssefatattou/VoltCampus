package fr.campus.energy;

import static fr.campus.energy.Model.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

class SupervisorTest {
    private final EnergyStore store = mock(EnergyStore.class);
    private final Integrations iot = mock(Integrations.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-03-11T10:00:00Z"), ZoneOffset.UTC);
    private final Device sensor = new Device(1, true, 24.5, 350, 240, false, false);
    private final Command command = new Command(Mode.MANUAL, true, false);
    private Supervisor supervisor;

    @BeforeEach
    void setUp() {
        when(store.settings()).thenReturn(new Settings(60, 25, 300, 8000));
        when(store.manual()).thenReturn(new HashMap<>());
        when(iot.devices()).thenReturn(List.of(sensor));
        supervisor = new Supervisor(store, iot, clock, mock(Predictor.class), false);
        supervisor.poll();
    }

    @Test
    void reportsOnlyActualMeasurementsAndConfirmsManualStateImmediately() {
        verify(store).save(clock.instant(), List.of(sensor));
        var updated = new Device(1, true, 24.5, 350, 420, true, false);
        when(iot.write(1, updated.actuators())).thenReturn(updated);
        supervisor.command(1, command);
        verify(store).mode(1, command);
        var rooms = supervisor.dashboard().rooms();
        assertThat(rooms).hasSize(10);
        assertThat(rooms.getFirst().mode()).isEqualTo(Mode.MANUAL);
        assertThat(rooms.getFirst().light()).isTrue();
        assertThat(rooms.getFirst().powerW()).isEqualTo(420);
        assertThat(rooms.getLast().online()).isFalse();
        supervisor.poll();
        verify(iot, times(2)).write(1, updated.actuators());
    }

    @Test
    void doesNotCommitUnconfirmedChangesAndRejectsOfflineCommands() {
        when(iot.write(eq(1), any())).thenThrow(new RestClientException("timeout"));
        assertThatThrownBy(() -> supervisor.command(1, command)).isInstanceOf(ResponseStatusException.class);
        verify(store, never()).mode(anyInt(), any());
        assertThat(supervisor.dashboard().rooms().getFirst().mode()).isEqualTo(Mode.AUTO);
        assertThatThrownBy(() -> supervisor.command(8, command)).isInstanceOf(ResponseStatusException.class);
        verify(iot, never()).write(eq(8), any());
    }
}
