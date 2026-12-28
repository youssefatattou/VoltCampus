package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Une décision n'est enregistrée par le service qu'après confirmation des actionneurs. */
final class Regulator {
    static final int AC_W = 1450;
    static final int PAUSE_SECONDS = 120;
    static final int RECOVERY_SECONDS = 180;

    record Memory(Instant vacantSince, Instant deferredSince, Instant protectedUntil) {
        static final Memory EMPTY = new Memory(null, null, null);
        boolean deferred() {
            return deferredSince != null;
        }
    }

    record Decision(Actuators target, Memory memory) {}

    static Map<Integer, Decision> plan(List<Device> sensors,
                                       Map<Integer, Memory> memory,
                                       Map<Integer, Actuators> manual,
                                       Settings settings, Forecast forecast, Instant now) {
        Map<Integer, Decision> plan = new HashMap<>();
        for (Device room : sensors) {
            Memory before = memory.getOrDefault(room.id(), Memory.EMPTY);
            Instant vacant = room.occupied() ? null
                    : before.vacantSince() == null ? now : before.vacantSince();
            Actuators target = manual.get(room.id());
            if (target == null) {
                if (vacant != null) {
                    target = now.isBefore(vacant.plusSeconds(settings.vacancySeconds()))
                            ? room.actuators() : new Actuators(false, false);
                } else {
                    // Hystérésis de 50 lx et 1 °C. La demande survit à une pause de délestage.
                    boolean light = room.lux() < settings.minLux() + (room.light() ? 50 : 0);
                    boolean cooling = room.temperature() >= settings.temperatureC()
                            || ((room.ac() || before.deferred())
                                && room.temperature() > settings.temperatureC() - 1);
                    target = new Actuators(light, cooling);
                }
            }
            Instant protectedUntil = before.deferred()
                    ? now.plusSeconds(RECOVERY_SECONDS) : before.protectedUntil();
            plan.put(room.id(), new Decision(target, new Memory(vacant, null, protectedUntil)));
        }

        if (forecast == null || forecast.powerW() <= settings.peakW()) {
            return plan;
        }
        long count = (long) Math.ceil((forecast.powerW() - settings.peakW()) / AC_W);
        // Conserver les pauses encore admissibles, puis privilégier les salles les plus fraîches.
        sensors.stream()
                .filter(d -> d.occupied() && !manual.containsKey(d.id()))
                .filter(d -> plan.get(d.id()).target().ac() && d.temperature() < settings.temperatureC() + 1.5)
                .filter(d -> eligible(memory.getOrDefault(d.id(), Memory.EMPTY), now))
                .sorted(Comparator.comparing((Device d) -> !memory.getOrDefault(d.id(), Memory.EMPTY).deferred())
                        .thenComparingDouble(Device::temperature).thenComparingInt(Device::id))
                .limit(count)
                .forEach(d -> {
                    Instant start = memory.getOrDefault(d.id(), Memory.EMPTY).deferredSince();
                    Actuators target = new Actuators(plan.get(d.id()).target().light(), false);
                    plan.put(d.id(), new Decision(target, new Memory(null, start == null ? now : start, null)));
                });
        return plan;
    }

    private static boolean eligible(Memory memory, Instant now) {
        if (memory.deferred()) {
            return now.isBefore(memory.deferredSince().plusSeconds(PAUSE_SECONDS));
        }
        return memory.protectedUntil() == null || !now.isBefore(memory.protectedUntil());
    }

    private Regulator() {}
}
