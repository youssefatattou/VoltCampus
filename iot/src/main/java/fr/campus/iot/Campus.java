package fr.campus.iot;

import static fr.campus.iot.Room.*;
import static org.eclipse.leshan.core.node.LwM2mSingleResource.newBooleanResource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.eclipse.leshan.client.californium.LeshanClient;
import org.eclipse.leshan.client.californium.LeshanClientBuilder;
import org.eclipse.leshan.client.object.Device;
import org.eclipse.leshan.client.object.Security;
import org.eclipse.leshan.client.object.Server;
import org.eclipse.leshan.client.resource.ObjectsInitializer;
import org.eclipse.leshan.core.model.ObjectLoader;
import org.eclipse.leshan.core.model.StaticModel;
import org.eclipse.leshan.core.node.LwM2mObjectInstance;
import org.eclipse.leshan.core.observation.Observation;
import org.eclipse.leshan.core.request.*;
import org.eclipse.leshan.core.response.ObserveResponse;
import org.eclipse.leshan.core.response.ReadResponse;
import org.eclipse.leshan.server.californium.LeshanServer;
import org.eclipse.leshan.server.californium.LeshanServerBuilder;
import org.eclipse.leshan.server.model.StaticModelProvider;
import org.eclipse.leshan.server.observation.ObservationListener;
import org.eclipse.leshan.server.registration.Registration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Un serveur et dix clients. L'API ne voit que les données reçues par CoAP. */
final class Campus implements AutoCloseable, ObservationListener {
    static final int COUNT = 10;
    private static final String LOOPBACK = "127.0.0.1";
    private static final Logger LOG = LoggerFactory.getLogger(Campus.class);
    private static final int TIMEOUT_MS = 1200;
    private static final long MAX_AGE = TimeUnit.SECONDS.toNanos(10);

    private final LeshanServer server;
    private final List<LeshanClient> clients = new ArrayList<>();
    private final ScheduledExecutorService timer = Executors.newScheduledThreadPool(2);
    private final Map<String, Sample> samples = new ConcurrentHashMap<>();

    record Sample(String registration, long received, long revision, LwM2mObjectInstance data) {
        boolean fresh(Registration current) {
            return current != null && registration.equals(current.getId()) && System.nanoTime() - received < MAX_AGE;
        }

        boolean light() { return (boolean) data.getResource(LIGHT).getValue(); }
        boolean ac() { return (boolean) data.getResource(AC).getValue(); }
        boolean occupied() { return (boolean) data.getResource(OCCUPIED).getValue(); }
        double temperature() { return (double) data.getResource(TEMPERATURE).getValue(); }
        long lux() { return (long) data.getResource(LUX).getValue(); }
        long powerW() { return (long) data.getResource(POWER).getValue(); }
    }

    Campus(int port) {
        var objects = new ArrayList<>(ObjectLoader.loadDefault());
        objects.add(MODEL);
        var model = new StaticModel(objects);
        server = new LeshanServerBuilder().setLocalAddress(LOOPBACK, port)
            .disableSecuredEndpoint().setObjectModelProvider(new StaticModelProvider(model)).build();
        server.getObservationService().addListener(this);
        try {
            server.start();
            String uri = "coap://" + LOOPBACK + ":" + server.getUnsecuredAddress().getPort();
            for (int id = 1; id <= COUNT; id++) startClient(id, uri, model);
            timer.scheduleWithFixedDelay(this::subscribe, 100, 2000, TimeUnit.MILLISECONDS);
            LOG.info("Serveur Leshan sur {} et {} salles démarrés", uri, COUNT);
        } catch (RuntimeException e) {
            close();
            throw e;
        }
    }

    private static String endpoint(int id) {
        return "salle-" + id;
    }

    private void startClient(int id, String uri, StaticModel model) {
        Room room = new Room(id);
        var objects = new ObjectsInitializer(model);
        objects.setInstancesForObject(0, Security.noSec(uri, 1));
        objects.setInstancesForObject(1, new Server(1, 300, BindingMode.U, false));
        objects.setInstancesForObject(3, new Device("Campus", "Salle virtuelle", endpoint(id), "U"));
        objects.setInstancesForObject(OBJECT, room);
        objects.setFactoryForObject(OBJECT, (m, i, used) -> new Room(id));
        var client = new LeshanClientBuilder(endpoint(id)).setLocalAddress(LOOPBACK, 0)
            .setObjects(objects.createAll()).build();
        clients.add(client);
        client.start();
        timer.scheduleAtFixedRate(room::advance, 3, 3, TimeUnit.SECONDS);
    }

    Sample latest(int id) {
        var sample = samples.get(endpoint(id));
        return sample != null && sample.fresh(server.getRegistrationService().getByEndpoint(endpoint(id)))
            ? sample : null;
    }

    /** Abonnement après enregistrement et reprise si les notifications cessent. */
    private void subscribe() {
        for (int id = 1; id <= COUNT; id++) {
            Registration registration = server.getRegistrationService().getByEndpoint(endpoint(id));
            if (registration == null || latest(id) != null) continue;
            try {
                server.getObservationService().cancelObservations(registration);
                server.send(registration, new ObserveRequest(OBJECT, 0), TIMEOUT_MS,
                    response -> recordSample(registration, response),
                    error -> LOG.warn("Observe impossible pour {}", registration.getEndpoint(), error));
            } catch (RuntimeException error) {
                LOG.warn("Abonnement à {} interrompu", registration.getEndpoint(), error);
            }
        }
    }

    private Sample recordSample(Registration registration, ReadResponse response) {
        if (response == null || !response.isSuccess() ||
            !(response.getContent() instanceof LwM2mObjectInstance instance)) return null;
        var revision = (long) instance.getResource(SEQUENCE).getValue();
        var sample = new Sample(registration.getId(), System.nanoTime(), revision, instance);
        // Une notification retardée ne doit pas annuler la relecture faite après une écriture.
        return samples.compute(registration.getEndpoint(), (endpoint, old) ->
            old != null && old.registration.equals(sample.registration) && old.revision > revision ? old : sample);
    }

    Sample control(int id, boolean light, boolean ac) throws InterruptedException {
        Registration client = server.getRegistrationService().getByEndpoint(endpoint(id));
        if (client == null) return null;
        var command = new WriteRequest(WriteRequest.Mode.UPDATE, OBJECT, 0,
            newBooleanResource(LIGHT, light), newBooleanResource(AC, ac));
        var ack = server.send(client, command, TIMEOUT_MS);
        if (ack == null || !ack.isSuccess()) return null;
        var check = recordSample(client, server.send(client, new ReadRequest(OBJECT, 0), TIMEOUT_MS));
        return check != null && check.light() == light && check.ac() == ac ? check : null;
    }

    @Override public void onResponse(Observation obs, Registration registration, ObserveResponse response) {
        recordSample(registration, response);
    }

    @Override public void onError(Observation obs, Registration registration, Exception error) {
        LOG.warn("Notification perdue pour {}", registration.getEndpoint(), error);
    }

    @Override public void newObservation(Observation obs, Registration registration) {
        LOG.info("Observation de {}", registration.getEndpoint());
    }

    @Override public void cancelled(Observation obs) {
        LOG.debug("Fin de l'observation {}", obs);
    }

    @Override public void close() {
        timer.shutdownNow();
        clients.forEach(client -> client.destroy(false));
        server.destroy();
    }
}
