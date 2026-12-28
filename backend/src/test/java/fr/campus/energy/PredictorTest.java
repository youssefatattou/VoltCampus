package fr.campus.energy;

import static fr.campus.energy.Model.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PredictorTest {
    private static final Instant NOW = Instant.parse("2026-02-10T10:00:00Z");

    @Test
    void stopsUsingAStalePredictionAfter150Seconds() {
        var clock = mock(Clock.class);
        var store = mock(EnergyStore.class);
        var ml = mock(Integrations.class);
        var predictor = new Predictor(store, ml, clock);
        var slots = IntStream.range(0, 576)
                .mapToObj(i -> new Sample(NOW.minusSeconds(300L * (575 - i)), 5500, 7, 24, 220))
                .toList();
        when(clock.instant()).thenReturn(NOW);
        when(store.history(NOW, 336, null, true)).thenReturn(slots);
        when(ml.predict(slots)).thenReturn(new Estimate(5400, 780, 563));
        predictor.refresh();
        assertThat(predictor.latest()).isEqualTo(new Forecast(5400, 780, 563, NOW));
        when(clock.instant()).thenReturn(NOW.plusSeconds(150));
        assertThat(predictor.latest()).isNull();
    }

    @Test
    void waitsForSufficientHistoryBeforeCallingFastApi() {
        var clock = mock(Clock.class);
        var store = mock(EnergyStore.class);
        var ml = mock(Integrations.class);
        var predictor = new Predictor(store, ml, clock);
        when(clock.instant()).thenReturn(NOW);
        when(store.history(NOW, 336, null, true)).thenReturn(List.of(new Sample(NOW, 5000, 7, 25, 240)));
        predictor.refresh();
        assertThat(predictor.latest()).isNull();
        verifyNoInteractions(ml);
    }
}
