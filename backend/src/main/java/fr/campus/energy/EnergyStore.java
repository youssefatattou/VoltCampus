package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@DependsOnDatabaseInitialization
class EnergyStore {
    private final JdbcTemplate db;

    EnergyStore(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional
    public Instant initialize(boolean seed, Instant now) {
        if (seed && !Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM measurement)", Boolean.class))) {
            insert(DemoHistory.generate(now), true);
        }
        Timestamp last = db.queryForObject(
                "SELECT max(measured_at) FROM measurement WHERE synthetic", Timestamp.class);
        return last == null ? null : last.toInstant();
    }

    @Transactional
    public void save(Instant at, List<Device> devices) {
        if (!devices.isEmpty()) {
            insert(devices.stream().map(d -> new Reading(at, d)).toList(), false);
        }
    }

    private void insert(List<Reading> readings, boolean synthetic) {
        db.batchUpdate("""
                INSERT INTO measurement (measured_at, room_id, occupied, temperature, lux,
                                         power_w, light, ac, synthetic)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, readings, 1000, (ps, entry) -> {
                    Device d = entry.device();
                    ps.setTimestamp(1, Timestamp.from(entry.at()));
                    ps.setInt(2, d.id());
                    ps.setBoolean(3, d.occupied());
                    ps.setDouble(4, d.temperature());
                    ps.setDouble(5, d.lux());
                    ps.setDouble(6, d.powerW());
                    ps.setBoolean(7, d.light());
                    ps.setBoolean(8, d.ac());
                    ps.setBoolean(9, synthetic);
                });
    }

    Settings settings() {
        return db.queryForObject("SELECT * FROM settings WHERE id=1", (rs, n) ->
                new Settings(rs.getInt("vacancy_seconds"), rs.getInt("temperature_c"),
                        rs.getInt("min_lux"), rs.getInt("peak_w")));
    }

    void settings(Settings s) {
        db.update("UPDATE settings SET vacancy_seconds=?, temperature_c=?, min_lux=?, peak_w=? WHERE id=1",
                s.vacancySeconds(), s.temperatureC(), s.minLux(), s.peakW());
    }

    Map<Integer, Actuators> manual() {
        Map<Integer, Actuators> result = new HashMap<>();
        db.query("SELECT * FROM manual_control", rs -> {
            result.put(rs.getInt("room_id"), new Actuators(rs.getBoolean("light"), rs.getBoolean("ac")));
        });
        return result;
    }

    void mode(int id, Command command) {
        if (command.mode() == Mode.AUTO) {
            db.update("DELETE FROM manual_control WHERE room_id=?", id);
        } else {
            db.update("""
                    INSERT INTO manual_control(room_id, light, ac) VALUES (?, ?, ?)
                    ON CONFLICT (room_id) DO UPDATE SET light=EXCLUDED.light, ac=EXCLUDED.ac
                    """, id, command.light(), command.ac());
        }
    }

    List<Sample> history(Instant now, int hours, Integer roomId, boolean training) {
        int step = training ? 300 : switch (hours) {
            case 1 -> 30;
            case 6, 12, 24 -> 300;
            case 168 -> 3600;
            default -> throw new IllegalArgumentException("Fenêtre non prise en charge");
        };
        // Somme spatiale à chaque lecture complète, puis moyenne temporelle.
        // Une salle absente ne doit pas provoquer une baisse fictive de puissance.
        String query = """
                WITH readings AS (
                    SELECT measured_at, date_bin(make_interval(secs => ?), measured_at, 'epoch') AS slot,
                           sum(power_w) AS watts,
                           count(*) FILTER (WHERE occupied) AS present,
                           avg(temperature) AS temp, avg(lux) AS lux
                    FROM measurement
                    WHERE measured_at BETWEEN ? AND ? AND (? = 0 OR room_id = ?)
                    GROUP BY measured_at
                    HAVING count(*) = ?
                )
                SELECT CASE WHEN ? THEN slot ELSE max(measured_at) END AS stamp,
                       avg(watts), round(avg(present)), avg(temp), avg(lux)
                FROM readings
                GROUP BY slot
                ORDER BY stamp
                """;
        int id = roomId == null ? 0 : roomId;
        return db.query(query, (rs, index) -> new Sample(rs.getTimestamp(1).toInstant(),
                rs.getDouble(2), rs.getInt(3), rs.getDouble(4), rs.getDouble(5)),
                step, Timestamp.from(now.minus(hours, ChronoUnit.HOURS)), Timestamp.from(now),
                id, id, id == 0 ? ROOMS : 1, training);
    }
}
