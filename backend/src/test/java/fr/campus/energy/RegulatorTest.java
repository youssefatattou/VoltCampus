package fr.campus.energy;

import static fr.campus.energy.Model.*;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RegulatorTest {
    private static final Settings DEFAULTS = new Settings(60, 25, 300, 8000);
    private static final Instant T = Instant.parse("2026-03-07T11:00:00Z");
    private static final Forecast PEAK = new Forecast(9000, 200, 3800, T);
    private static final Device WARM = new Device(1, true, 25.3, 280, 240, false, false);
    private static final Device EMPTY = new Device(1, false, 26, 250, 1690, true, true);

    private static Regulator.Decision step(Device sensor, Regulator.Memory previous, Forecast forecast,
                                            long seconds) {
        return Regulator.plan(List.of(sensor), Map.of(1, previous), Map.of(),
                DEFAULTS, forecast, T.plusSeconds(seconds)).get(1);
    }

    @Test
    void startsCoolingAndLightingAndAvoidsRapidToggling() {
        var start = step(WARM, Regulator.Memory.EMPTY, null, 0);
        assertThat(start.target()).isEqualTo(new Actuators(true, true));
        var marginal = new Device(1, true, 24.1, 349, 1870, true, true);
        assertThat(step(marginal, start.memory(), null, 5).target()).isEqualTo(start.target());
        var satisfied = new Device(1, true, 24, 350, 1870, true, true);
        assertThat(step(satisfied, start.memory(), null, 10).target()).isEqualTo(new Actuators(false, false));
    }

    @Test
    void turnsOffAfterVacancyGracePeriodAndResetsOnReentry() {
        var waiting = step(EMPTY, Regulator.Memory.EMPTY, null, 0);
        assertThat(step(EMPTY, waiting.memory(), PEAK, 59).target()).isEqualTo(EMPTY.actuators());
        assertThat(step(EMPTY, waiting.memory(), null, 60).target()).isEqualTo(new Actuators(false, false));
        var returned = step(WARM, waiting.memory(), null, 59);
        assertThat(step(EMPTY, returned.memory(), null, 60).target()).isEqualTo(EMPTY.actuators());
    }

    @Test
    void manualOverridesSurviveVacancyAndPeak() {
        var waiting = step(EMPTY, Regulator.Memory.EMPTY, null, 0);
        var manual = new Actuators(false, true);
        var plan = Regulator.plan(List.of(EMPTY), Map.of(1, waiting.memory()), Map.of(1, manual),
                DEFAULTS, PEAK, T.plusSeconds(61));
        assertThat(plan.get(1).target()).isEqualTo(manual);
        assertThat(plan.get(1).memory().deferred()).isFalse();
    }

    @Test
    void choosesOnlyTheCoolestEligibleRoomWhenOnePauseSuffices() {
        var cool = new Device(2, true, 25.1, 400, 1690, false, true);
        var manual = new Device(3, true, 24.8, 360, 1690, false, true);
        var hot = new Device(4, true, 26.5, 400, 1690, false, true);
        var rooms = List.of(WARM, cool, manual, hot);
        var overrides = Map.of(3, manual.actuators());
        var plan = Regulator.plan(rooms, Map.of(), overrides, DEFAULTS, PEAK, T);
        assertThat(plan.get(2).memory().deferred()).isTrue();
        assertThat(plan.get(1).target().ac()).isTrue();
        var high = new Forecast(18_000, 200, 3800, T);
        var severe = Regulator.plan(rooms, Map.of(), overrides, DEFAULTS, high, T);
        assertThat(severe.get(1).memory().deferred()).isTrue();
        assertThat(severe.get(2).memory().deferred()).isTrue();
        assertThat(severe.get(3).target().ac()).isTrue();
        assertThat(severe.get(4).target().ac()).isTrue();
    }

    @Test
    void limitsPauseAllowsRecoveryAndRestoresCoolingIfPredictionDisappears() {
        var first = step(WARM, Regulator.Memory.EMPTY, PEAK, 0);
        assertThat(first.memory().deferred()).isTrue();
        assertThat(first.target()).isEqualTo(new Actuators(true, false));
        assertThat(step(WARM, first.memory(), null, 5).target().ac()).isTrue();
        var last = step(WARM, first.memory(), PEAK, 119);
        assertThat(last.memory().deferred()).isTrue();
        var resumed = step(WARM, last.memory(), PEAK, 120);
        assertThat(resumed.target().ac()).isTrue();
        assertThat(step(WARM, resumed.memory(), PEAK, 299).memory().deferred()).isFalse();
        assertThat(step(WARM, resumed.memory(), PEAK, 300).memory().deferred()).isTrue();
    }

    @Test
    void protectsComfortEvenIfThePeakPersists() {
        var pending = step(WARM, Regulator.Memory.EMPTY, PEAK, 0);
        var hot = new Device(1, true, 26.5, 280, 420, true, false);
        var next = step(hot, pending.memory(), PEAK, 10);
        assertThat(next.target().ac()).isTrue();
        assertThat(next.memory().deferred()).isFalse();
    }

    @Test
    void seedIsCompleteReproducibleAndEndsBeforeCurrentSlot() {
        var readings = DemoHistory.generate(T);
        assertThat(readings).hasSize(40320).isEqualTo(DemoHistory.generate(T.plusSeconds(12)));
        assertThat(readings.getFirst().at()).isEqualTo(T.minusSeconds(14 * 86400L));
        assertThat(readings.getLast().at()).isEqualTo(T.minusSeconds(300));
        assertThat(readings.stream().map(Reading::at).distinct().count()).isEqualTo(4032);
    }
}
