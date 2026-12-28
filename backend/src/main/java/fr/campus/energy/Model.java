package fr.campus.energy;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;

final class Model {
    static final int ROOMS = 10;

    enum Mode { AUTO, MANUAL }

    record Settings(@Min(0) @Max(3600) int vacancySeconds,
                    @Min(18) @Max(30) int temperatureC,
                    @Min(50) @Max(1000) int minLux,
                    @Min(1000) @Max(20000) int peakW) {}

    record Command(@NotNull Mode mode, boolean light, boolean ac) {}
    record Actuators(boolean light, boolean ac) {}

    record Device(int id, boolean occupied, double temperature, double lux,
                  double powerW, boolean light, boolean ac) {
        Actuators actuators() {
            return new Actuators(light, ac);
        }
    }

    record Room(int id, boolean occupied, double temperature, double lux, double powerW,
                boolean light, boolean ac, Mode mode, boolean deferred, boolean online) {}

    record Reading(Instant at, Device device) {}
    record Sample(Instant at, double powerW, int occupied, double temperature, double lux) {}
    record Estimate(double powerW, double maeW, int trainingRows) {}
    record Forecast(double powerW, double maeW, int trainingRows, Instant at) {}
    record Dashboard(Instant at, List<Room> rooms, Settings settings, Forecast forecast,
                     Instant seededUntil) {}

    private Model() {}
}
