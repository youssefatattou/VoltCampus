package fr.campus.iot;

import static org.junit.jupiter.api.Assertions.*;

import com.eclipsesource.json.Json;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class CampusTest {
    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("Aucune réponse LwM2M dans le délai prévu");
            Thread.sleep(50);
        }
    }

    private static HttpResponse<String> request(HttpClient client, String url, String body) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5));
        if (body != null) req.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body));
        return client.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test @Timeout(40)
    void registrationObserveWriteAndReadOverUdp() throws Exception {
        // Des ports libres permettent d'exécuter le test pendant une démonstration.
        try (var campus = new Campus(0);
             var api = new HttpApi(campus, new InetSocketAddress("127.0.0.1", 0));
             var client = HttpClient.newHttpClient()) {
            String url = "http://127.0.0.1:" + api.port() + "/devices";
            await(() -> IntStream.rangeClosed(1, 10).allMatch(id -> campus.latest(id) != null));
            var first = campus.latest(1);
            await(() -> campus.latest(1) != null && campus.latest(1).revision() > first.revision());
            var devices = Json.parse(request(client, url, null).body()).asArray();
            assertEquals(10, devices.size());
            for (int i = 0; i < devices.size(); i++) assertEquals(i + 1, devices.get(i).asObject().getInt("id", 0));

            String command = "{\"light\":true,\"ac\":false}";
            assertEquals(400, request(client, url + "/1", "{\"light\":false}").statusCode());
            assertEquals(400, request(client, url + "/1", "{\"light\":1,\"ac\":false}").statusCode());
            assertEquals(400, request(client, url + "/1", "[]").statusCode());
            assertEquals(404, request(client, url + "/11", command).statusCode());
            var write = request(client, url + "/1", command);
            assertEquals(200, write.statusCode(), write.body());
            var readback = Json.parse(write.body()).asObject();
            assertTrue(readback.get("light").asBoolean());
            assertFalse(readback.get("ac").asBoolean());
            assertTrue(readback.getInt("powerW", -1) < 500);
            assertTrue(campus.latest(1).light());
            assertFalse(campus.latest(1).ac());
        }
    }
}
