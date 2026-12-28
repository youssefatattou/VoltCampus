package fr.campus.iot;

import static org.eclipse.leshan.core.model.ResourceModel.Operations.*;
import static org.eclipse.leshan.core.model.ResourceModel.Type.*;

import org.eclipse.leshan.client.resource.BaseInstanceEnabler;
import org.eclipse.leshan.client.servers.ServerIdentity;
import org.eclipse.leshan.core.model.ObjectModel;
import org.eclipse.leshan.core.model.ResourceModel;
import org.eclipse.leshan.core.node.LwM2mObjectInstance;
import org.eclipse.leshan.core.node.LwM2mResource;
import org.eclipse.leshan.core.response.ReadResponse;
import org.eclipse.leshan.core.response.WriteResponse;

/** Une instance de cet objet expérimental par client LwM2M. */
final class Room extends BaseInstanceEnabler {
    static final int OBJECT = 33000;
    static final int OCCUPIED = 0, TEMPERATURE = 1, LUX = 2, POWER = 3, LIGHT = 4, AC = 5, SEQUENCE = 6;

    static final ObjectModel MODEL = new ObjectModel(OBJECT, "Salle", "Simulation du campus", "1.0", false, false,
        new ResourceModel(OCCUPIED, "Présence", R, false, true, BOOLEAN, "", "", ""),
        new ResourceModel(TEMPERATURE, "Température", R, false, true, FLOAT, "", "Cel", ""),
        new ResourceModel(LUX, "Éclairement naturel", R, false, true, INTEGER, "", "lx", ""),
        new ResourceModel(POWER, "Puissance", R, false, true, INTEGER, "", "W", ""),
        new ResourceModel(LIGHT, "Éclairage", RW, false, true, BOOLEAN, "", "", ""),
        new ResourceModel(AC, "Climatisation", RW, false, true, BOOLEAN, "", "", ""),
        new ResourceModel(SEQUENCE, "Révision", R, false, true, INTEGER, "", "", ""));

    private final int number;
    private long tick, revision;
    private boolean light, ac;
    private double temperature;

    Room(int number) {
        super(0);
        this.number = number;
        temperature = 22.5 + (number * 3.7) % 5.6;
        light = occupied() && illuminance() < 300;
        ac = occupied() && temperature > 25;
    }

    private boolean occupied() {
        // Cours décalés de 21 secondes entre deux salles, période de 210 secondes.
        return (tick + 7 * (number - 1)) % 70 < 46;
    }

    private long illuminance() {
        return Math.round(335 + 265 * Math.sin(0.06 * tick + 2.4 * number));
    }

    private long power() {
        return 60 + Math.round(5 * Math.sin(tick * 1.7 + number))
            + (occupied() ? 180 : 0) + (light ? 180 : 0) + (ac ? 1450 : 0);
    }

    void advance() {
        synchronized (this) {
            tick++;
            revision++;
            double equilibrium = 26.5 + (occupied() ? 3 : 0) + illuminance() / 400.0
                + (light ? .4 : 0) - (ac ? 12 : 0);
            temperature = Math.clamp(temperature + 0.035 * (equilibrium - temperature), 20, 30);
        }
        // Leshan doit pouvoir relire la salle sans attendre notre verrou.
        fireResourcesChange(OCCUPIED, TEMPERATURE, LUX, POWER, SEQUENCE);
    }

    @Override
    public synchronized ReadResponse read(ServerIdentity peer) {
        // Garde les sept valeurs d'une même notification cohérentes.
        return super.read(peer);
    }

    @Override
    public synchronized ReadResponse read(ServerIdentity peer, int id) {
        return switch (id) {
            case OCCUPIED -> ReadResponse.success(id, occupied());
            case TEMPERATURE -> ReadResponse.success(id, Math.round(temperature * 10) / 10.0);
            case LUX -> ReadResponse.success(id, illuminance());
            case POWER -> ReadResponse.success(id, power());
            case LIGHT -> ReadResponse.success(id, light);
            case AC -> ReadResponse.success(id, ac);
            case SEQUENCE -> ReadResponse.success(id, revision);
            default -> ReadResponse.notFound();
        };
    }

    @Override
    public WriteResponse write(ServerIdentity peer, int id, LwM2mResource value) {
        if (id != LIGHT && id != AC) return WriteResponse.methodNotAllowed();
        return write(peer, false, new LwM2mObjectInstance(0, value));
    }

    @Override
    public WriteResponse write(ServerIdentity peer, boolean replace, LwM2mObjectInstance update) {
        var values = update.getResources();
        for (var resource : values.values()) {
            if (resource.getId() != LIGHT && resource.getId() != AC) return WriteResponse.methodNotAllowed();
            if (!(resource.getValue() instanceof Boolean)) return WriteResponse.badRequest("Booléen attendu");
        }
        if (values.isEmpty() || (replace && values.size() != 2)) {
            return WriteResponse.badRequest("Commande incomplète");
        }
        synchronized (this) {
            if (values.containsKey(LIGHT)) light = (boolean) values.get(LIGHT).getValue();
            if (values.containsKey(AC)) ac = (boolean) values.get(AC).getValue();
            revision++;
        }
        fireResourcesChange(LIGHT, AC, POWER, SEQUENCE);
        return WriteResponse.success();
    }
}
