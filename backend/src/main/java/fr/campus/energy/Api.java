package fr.campus.energy;

import static fr.campus.energy.Model.*;

import jakarta.validation.Valid;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class Api {
    private final Supervisor supervisor;
    private final EnergyStore store;
    private final Clock clock;

    Api(Supervisor supervisor, EnergyStore store, Clock clock) {
        this.supervisor = supervisor;
        this.store = store;
        this.clock = clock;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        store.settings();
        return Map.of("status", "UP");
    }

    @GetMapping("/dashboard")
    Dashboard dashboard() {
        return supervisor.dashboard();
    }

    @GetMapping("/history")
    List<Sample> history(@RequestParam(defaultValue = "24") int hours,
                         @RequestParam(required = false) Integer roomId) {
        if (!Set.of(1, 6, 12, 24, 168).contains(hours)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Durée non prise en charge");
        }
        if (roomId != null) checkId(roomId);
        return store.history(clock.instant(), hours, roomId, false);
    }

    @PutMapping("/rooms/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void command(@PathVariable int id, @Valid @RequestBody Command command) {
        checkId(id);
        supervisor.command(id, command);
    }

    @PutMapping("/settings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void settings(@Valid @RequestBody Settings settings) {
        supervisor.settings(settings);
    }

    private static void checkId(int id) {
        if (id < 1 || id > ROOMS) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Salle inconnue");
        }
    }
}
