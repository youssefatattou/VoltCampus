package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

@Service
class Predictor {
    private static final Logger log = LoggerFactory.getLogger(Predictor.class);
    private final EnergyStore store;
    private final Integrations clients;
    private final Clock clock;
    private volatile Forecast forecast;

    Predictor(EnergyStore store, Integrations clients, Clock clock) {
        this.store = store;
        this.clients = clients;
        this.clock = clock;
    }

    // Le calcul de la forêt ne bloque ni la collecte ni la commande manuelle.
    @Scheduled(initialDelay = 1500, fixedDelay = 60_000)
    void refresh() {
        Instant now = clock.instant();
        var samples = store.history(now, 14 * 24, null, true);
        if (samples.size() < 576 || samples.getLast().at().isBefore(now.minusSeconds(600))) {
            forecast = null;
            return;
        }
        try {
            Estimate e = clients.predict(samples);
            forecast = new Forecast(e.powerW(), e.maeW(), e.trainingRows(), now);
        } catch (RestClientException failure) {
            log.warn("Prévision indisponible : {}", failure.getMessage());
        }
    }

    Forecast latest() {
        Forecast current = forecast;
        return current != null && current.at().plusSeconds(150).isAfter(clock.instant()) ? current : null;
    }
}
