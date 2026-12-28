package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Service
class Supervisor {
    private static final Logger log = LoggerFactory.getLogger(Supervisor.class);
    private final Integrations clients;
    private final EnergyStore store;
    private final Clock clock;
    private final Predictor predictor;
    private final Instant seededUntil;
    private final Map<Integer, Device> online = new HashMap<>();
    private final Map<Integer, Regulator.Memory> memory = new HashMap<>();
    private final Map<Integer, Actuators> manual;
    private Settings settings;
    private Instant at;

    Supervisor(EnergyStore store, Integrations clients, Clock clock, Predictor predictor,
               @Value("${seed.history}") boolean seed) {
        this.store = store;
        this.clients = clients;
        this.clock = clock;
        this.predictor = predictor;
        this.at = clock.instant();
        this.seededUntil = store.initialize(seed, at);
        this.settings = store.settings();
        this.manual = store.manual();
    }

    // Sérialise la boucle et les ordres HTTP pour qu'un ancien plan n'écrase pas un ordre récent.
    @Scheduled(fixedDelayString = "${poll.ms:5000}")
    synchronized void poll() {
        List<Device> devices;
        try {
            devices = clients.devices();
        } catch (RestClientException ex) {
            log.warn("Lecture IoT indisponible : {}", ex.getMessage());
            online.clear();
            memory.clear();
            return;
        }
        Instant now = clock.instant();
        store.save(now, devices);
        at = now;
        online.clear();
        devices.forEach(d -> online.put(d.id(), d));
        memory.keySet().retainAll(online.keySet());
        var plan = Regulator.plan(devices, memory, manual, settings, predictor.latest(), now);
        for (Device d : devices) {
            var decision = plan.get(d.id());
            try {
                if (!decision.target().equals(d.actuators())) {
                    online.put(d.id(), clients.write(d.id(), decision.target()));
                }
                memory.put(d.id(), decision.memory());
            } catch (RestClientException ex) {
                log.warn("Action non confirmée en salle {} : {}", d.id(), ex.getMessage());
                online.remove(d.id());
            }
        }
    }

    synchronized void command(int id, Command command) {
        if (!online.containsKey(id)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Salle inaccessible");
        }
        var proposed = new HashMap<>(manual);
        if (command.mode() == Mode.AUTO) {
            proposed.remove(id);
        } else {
            proposed.put(id, new Actuators(command.light(), command.ac()));
        }
        var decision = Regulator.plan(List.copyOf(online.values()), memory, proposed, settings,
                predictor.latest(), clock.instant()).get(id);
        try {
            Device updated = clients.write(id, decision.target());
            store.mode(id, command);
            manual.clear();
            manual.putAll(proposed);
            memory.put(id, decision.memory());
            online.put(id, updated);
        } catch (RestClientException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Commande non confirmée", ex);
        }
    }

    synchronized void settings(Settings desired) {
        store.settings(desired);
        settings = desired;
    }

    synchronized Dashboard dashboard() {
        List<Room> rooms = IntStream.rangeClosed(1, ROOMS).mapToObj(id -> {
            Mode mode = manual.containsKey(id) ? Mode.MANUAL : Mode.AUTO;
            Device d = online.get(id);
            if (d == null) {
                return new Room(id, false, 0, 0, 0, false, false, mode, false, false);
            }
            boolean deferred = memory.getOrDefault(id, Regulator.Memory.EMPTY).deferred();
            return new Room(id, d.occupied(), d.temperature(), d.lux(), d.powerW(),
                    d.light(), d.ac(), mode, deferred, true);
        }).toList();
        return new Dashboard(at, rooms, settings, predictor.latest(), seededUntil);
    }
}
