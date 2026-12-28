package fr.campus.iot;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.eclipsesource.json.Json;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;
import com.eclipsesource.json.ParseException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Passerelle HTTP réservée au réseau interne de la simulation. */
public final class HttpApi implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(HttpApi.class);
    private final Campus campus;
    private final HttpServer http;
    private final java.util.concurrent.ExecutorService handlers = Executors.newFixedThreadPool(4);

    HttpApi(Campus campus, InetSocketAddress address) throws IOException {
        this.campus = campus;
        http = HttpServer.create(address, 32);
        http.createContext("/", this::handle);
        http.setExecutor(handlers);
        http.start();
    }

    int port() { return http.getAddress().getPort(); }

    private static JsonObject json(int id, Campus.Sample sample) {
        return Json.object().add("id", id).add("occupied", sample.occupied())
            .add("temperature", sample.temperature()).add("lux", sample.lux())
            .add("powerW", sample.powerW()).add("light", sample.light()).add("ac", sample.ac());
    }

    private static void respond(HttpExchange exchange, int status, JsonValue response) throws IOException {
        byte[] bytes = response.toString().getBytes(UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/devices") || path.equals("/health")) {
                if (!method.equals("GET")) {
                    respond(exchange, 405, Json.object().add("error", "GET requis"));
                    return;
                }
                var devices = Json.array();
                for (int id = 1; id <= Campus.COUNT; id++) {
                    Campus.Sample sample = campus.latest(id);
                    if (sample != null) devices.add(json(id, sample));
                }
                respond(exchange, 200, path.equals("/health")
                    ? Json.object().add("connected", devices.size()).add("expected", Campus.COUNT) : devices);
            } else if (path.matches("/devices/([1-9]|10)")) {
                if (!method.equals("PUT")) {
                    respond(exchange, 405, Json.object().add("error", "PUT requis"));
                    return;
                }
                control(exchange, Integer.parseInt(path.substring("/devices/".length())));
            } else {
                respond(exchange, 404, Json.object().add("error", "Route ou salle inconnue"));
            }
        }
    }

    private void control(HttpExchange exchange, int id) throws IOException {
        byte[] bytes = exchange.getRequestBody().readNBytes(1025);
        if (bytes.length > 1024) {
            respond(exchange, 413, Json.object().add("error", "Corps trop volumineux"));
            return;
        }
        JsonObject command;
        try {
            command = Json.parse(new String(bytes, UTF_8)).asObject();
            if (command.size() != 2 || command.get("light") == null || !command.get("light").isBoolean()
                || command.get("ac") == null || !command.get("ac").isBoolean()) {
                throw new IllegalArgumentException();
            }
        } catch (ParseException | UnsupportedOperationException | IllegalArgumentException e) {
            respond(exchange, 400, Json.object().add("error", "Deux booléens attendus, light et ac"));
            return;
        }

        Campus.Sample result = null;
        try {
            result = campus.control(id, command.get("light").asBoolean(), command.get("ac").asBoolean());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOG.warn("Échec de commande sur la salle {}", id, e);
        }
        if (result == null) {
            respond(exchange, 502, Json.object().add("error", "Commande LwM2M non confirmée"));
        } else {
            respond(exchange, 200, json(id, result));
        }
    }

    @Override public void close() {
        http.stop(0);
        handlers.shutdownNow();
    }

    public static void main(String[] args) throws IOException {
        var campus = new Campus(5683);
        try {
            var api = new HttpApi(campus, new InetSocketAddress("0.0.0.0", 8090));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                api.close();
                campus.close();
            }));
            LOG.info("API disponible sur le port {}", api.port());
        } catch (IOException | RuntimeException e) {
            campus.close();
            throw e;
        }
    }
}
