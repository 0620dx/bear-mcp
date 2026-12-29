package dev.bearmcp.lab;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ToolLabTest {
    static ToolLab lab;
    static final ObjectMapper json = new ObjectMapper();
    static final HttpClient client = HttpClient.newHttpClient();
    static final String ORDER = "/finance/tools/cod_reconcile";
    static final String BATCH = "{\"site\":\"SA\",\"batch\":\"C-001\"}";

    @BeforeAll static void start() throws Exception { lab = new ToolLab(0); }
    @AfterAll static void stop() { lab.close(); }

    HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + lab.port() + path));
    }

    HttpResponse<String> send(HttpRequest.Builder req, int status) throws Exception {
        var response = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return response;
    }

    String post(String path, String input, int status) throws Exception {
        return send(request("/api/demo" + path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(input)), status).body();
    }

    @Test void profilesAreIsolated() throws Exception {
        for (var profile : Map.of("ops", 1, "analyst", 2, "split", 2, "finance", 3).entrySet()) {
            String path = "/api/demo/" + profile.getKey() + "/tools";
            var tools = json.readTree(send(request(path), 200).body()).get("tools");
            assertEquals(profile.getValue(), tools.size());
        }
        send(request("/api/demo/root/tools"), 404);
    }

    @Test void fixtureReconciliation() throws Exception {
        var result = json.readTree(post(ORDER, BATCH, 200));
        assertEquals(300, result.at("/data/difference").asInt());
        assertFalse(result.get("traceId").asText().isBlank());
        assertTrue(result.get("demo").asBoolean());
    }

    @Test void hiddenToolAndSiteAreRechecked() throws Exception {
        assertTrue(post("/split/tools/cod_reconcile", BATCH, 403).contains("FORBIDDEN"));
        post(ORDER, BATCH.replace("SA", "QA"), 403);
        post("/ops/tools/unknown", BATCH, 404);
    }

    @Test void malformedAndOverriddenInputRejected() throws Exception {
        post(ORDER, BATCH + "{}", 400);
        post(ORDER, "{\"site\":\"SA\"," + BATCH.substring(1), 400);
        post(ORDER, "{\"profile\":\"finance\"," + BATCH.substring(1), 400);
        post(ORDER, "x".repeat(8193), 413);
    }

    @Test void methodContentAndOriginRestrictions() throws Exception {
        send(request("/api/demo" + ORDER), 405);
        send(request("/api/demo" + ORDER).POST(HttpRequest.BodyPublishers.ofString(BATCH)), 415);
        send(request("/api/health").header("Origin", "https://example.invalid"), 403);
        assertTrue(send(request("/api/health"), 200).body().contains("UP"));
    }
}
