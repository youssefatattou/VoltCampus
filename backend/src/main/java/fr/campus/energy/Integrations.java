package fr.campus.energy;

import static fr.campus.energy.Model.*;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class Integrations {
    private final RestClient iot;
    private final RestClient ml;

    Integrations(RestClient.Builder builder, @Value("${iot.url}") String iotUrl,
                 @Value("${prediction.url}") String predictionUrl) {
        this.iot = client(builder, iotUrl, 5);
        this.ml = client(builder, predictionUrl, 20);
    }

    private static RestClient client(RestClient.Builder builder, String baseUrl, int seconds) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(seconds));
        return builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
    }

    List<Device> devices() {
        Device[] values = iot.get().uri("/devices").retrieve().body(Device[].class);
        if (values == null || Arrays.stream(values).anyMatch(d -> d == null || d.id() < 1 || d.id() > ROOMS)
                || Arrays.stream(values).map(Device::id).distinct().count() != values.length) {
            throw new RestClientException("Réponse du serveur IoT invalide");
        }
        return List.of(values);
    }

    Device write(int room, Actuators target) {
        var updated = iot.put().uri("/devices/{id}", room).body(target).retrieve().body(Device.class);
        if (updated == null || updated.id() != room || !updated.actuators().equals(target)) {
            throw new RestClientException("Commande non confirmée par la salle " + room);
        }
        return updated;
    }

    Estimate predict(List<Sample> samples) {
        Estimate estimate = ml.post().uri("/predict").body(Map.of("samples", samples))
                .retrieve().body(Estimate.class);
        if (estimate == null || !Double.isFinite(estimate.powerW()) || estimate.powerW() < 0
                || !Double.isFinite(estimate.maeW()) || estimate.maeW() < 0 || estimate.trainingRows() <= 0) {
            throw new RestClientException("Estimation invalide");
        }
        return estimate;
    }
}
