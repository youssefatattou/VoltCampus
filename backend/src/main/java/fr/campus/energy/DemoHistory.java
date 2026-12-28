package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Jeu de démarrage reproductible. Aucune ligne de démo n'est présentée comme issue de Leshan. */
final class DemoHistory {
    private static final ZoneId ZONE = ZoneId.of("Europe/Paris");
    private static final int SLOTS = 14 * 24 * 12;

    static List<Reading> generate(Instant now) {
        Instant end = Instant.ofEpochSecond(now.getEpochSecond() / 300 * 300);
        Random random = new Random(7827);
        List<Reading> readings = new ArrayList<>(SLOTS * ROOMS);
        for (int id = 1; id <= ROOMS; id++) {
            boolean present = false, light = false, cooling = false;
            double temperature = 22.5 + 0.3 * id;
            for (int slot = SLOTS; slot > 0; slot--) {
                Instant at = end.minusSeconds(300L * slot);
                var local = at.atZone(ZONE);
                double hour = local.getHour() + local.getMinute() / 60.0;
                double sunlight = Math.max(0, Math.sin((hour - 6) * Math.PI / 14));
                boolean weekend = local.getDayOfWeek().getValue() >= 6;
                // Les cours commencent à des heures décalées, par blocs d'une heure.
                if (slot == SLOTS || local.getMinute() == (id % 4) * 15) {
                    double probability = hour >= 8 && hour < 19 ? 0.79 : 0.16;
                    if (hour >= 12 && hour < 14) probability -= 0.17;
                    present = random.nextDouble() < probability * (weekend ? 0.55 : 1.0);
                }
                double lux = Math.round(70 + sunlight * (190 + 34 * id) + random.nextDouble() * 28);
                temperature += (20 + 7 * sunlight + (present ? 3 : 0) - temperature) * 0.11
                        + random.nextGaussian() * 0.09 - (cooling ? 0.84 : 0);
                light = present && lux < (light ? 350 : 300);
                cooling = present && temperature >= (cooling ? 24 : 25);
                int watts = 60 + (present ? 180 : 0) + (light ? 180 : 0) + (cooling ? Regulator.AC_W : 0);
                var device = new Device(id, present, Math.round(temperature * 10) / 10.0,
                        lux, watts, light, cooling);
                readings.add(new Reading(at, device));
            }
        }
        return readings;
    }

    private DemoHistory() {}
}
