package dev.bearmcp.release;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;

import static java.util.Map.of;

/** Synthetic loopback services only. No production secrets or third-party URLs. */
abstract class LocalApi {
    static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    record Html(String page) {}
    record Reply(int status, Object value) {}
    static final class Failure extends RuntimeException {
        final int status;
        final String code;
        Failure(int status, String code) {
            super(code);
            this.code = code;
            this.status = status;
        }
    }

    static void require(boolean ok, int status, String code) {
        if (!ok) throw new Failure(status, code);
    }

    static void keys(JsonNode body, String... names) {
        var actual = new HashSet<String>();
        body.fieldNames().forEachRemaining(actual::add);
        require(body.isObject() && actual.equals(Set.of(names)), 400, "INVALID_FIELDS");
    }

    static String field(JsonNode data, String name, String regex) {
        var value = data.path(name);
        require(value.isTextual() && value.textValue().matches(regex), 400, "INVALID_" + name);
        return value.textValue();
    }

    static String token() { return UUID.randomUUID().toString(); }
    static int port(String key, int fallback) {
        int value = Integer.parseInt(System.getenv().getOrDefault(key, String.valueOf(fallback)));
        require(value > 1024 && value <= 65535, 400, "INVALID_PORT");
        return value;
    }
    abstract Object route(String method, String path, ObjectNode body, String bearer) throws Exception;

    private void serve(HttpExchange x, int port, String page) throws IOException {
        try (x) {
            var headers = x.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'");
            headers.set("Referrer-Policy", "no-referrer");
            String type = "application/json";
            int status = 200;
            byte[] bytes;
            try {
                var h = x.getRequestHeaders();
                String host = "127.0.0.1:" + port;
                String origin = h.getFirst("Origin");
                require(host.equals(h.getFirst("Host")) && (origin == null || origin.equals("http://" + host)),
                        403, "LOCAL_ONLY");
                String path = x.getRequestURI().getRawPath(), method = x.getRequestMethod();
                if (method.equals("GET") && (Set.of("/", "/ui.js", "/ui.css").contains(path) || (page.equals("studio") && Set.of("/versions.js","/library.js","/flows.js","/console.js","/console.css","/hub.js","/hub.css").contains(path)))) {
                    String file = path.equals("/") ? page + ".html" : path.equals("/ui.js") ? page + ".js" : path.substring(1);
                    type = path.equals("/") ? "text/html" : path.endsWith(".js") ? "text/javascript" : "text/css";
                    try (var stream = LocalApi.class.getResourceAsStream("/release/" + file)) {
                        bytes = Objects.requireNonNull(stream).readAllBytes();
                    }
                } else {
                    var body = JSON.createObjectNode();
                    if (method.equals("POST")) {
                        var mime = h.getFirst("Content-Type");
                        require(mime != null && mime.split(";", 2)[0].trim().equalsIgnoreCase("application/json"), 415, "JSON_REQUIRED");
                        int limit=Set.of("/api/import","/api/hub/save","/api/hub/inspect").contains(path) ? 524288 : 16384;
                        byte[] data = x.getRequestBody().readNBytes(limit+1);
                        require(data.length <= limit, 413, "BODY_TOO_LARGE");
                        try {
                            var parsed = JSON.readTree(data);
                            require(parsed instanceof ObjectNode, 400, "INVALID_JSON");
                            body = (ObjectNode) parsed;
                        } catch (IOException malformed) { throw new Failure(400, "INVALID_JSON"); }
                    } else {
                        require(method.equals("GET"), 405, "METHOD");
                        String query = x.getRequestURI().getRawQuery();
                        if (query != null) {
                            var resource=page.equals("erp") && path.startsWith("/v1/") ? Commerce.find(path.substring(4)):null;
                            String param=resource==null?"sku":resource.param();
                            require((resource!=null||Set.of("/inventory","/inventory/v2","/products").contains(path))
                                    && query.matches("site=[A-Z]{2}&"+param+"=[A-Z0-9-]{1,32}"),400,"INVALID_QUERY");
                            body.put("site",query.substring(5,7)).put(param,query.substring(9+param.length()));
                        }
                    }
                    String auth = h.getFirst("Authorization");
                    Object result = route(method, path, body,
                            auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "");
                    if (result instanceof Html html) {
                        type = "text/html";
                        bytes = html.page().getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    } else {
                        if (result instanceof Reply reply) {
                            status = reply.status();
                            result = reply.value();
                        }
                        bytes = JSON.writeValueAsBytes(result);
                    }
                }
            } catch (Failure e) {
                status = e.status;
                bytes = JSON.writeValueAsBytes(of("error", e.code));
            } catch (Exception e) {
                status = 500;
                System.err.println("Local API: " + e.getClass().getSimpleName());
                bytes = JSON.writeValueAsBytes(of("error", "INTERNAL"));
            }
            headers.set("Content-Type", type + "; charset=utf-8");
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
        }
    }

    void listen(int port, String page) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("1".equals(System.getenv("BEAR_DOCKER"))?"0.0.0.0":"127.0.0.1", port), 32);
        var pool = Executors.newFixedThreadPool(8);
        server.setExecutor(pool);
        server.createContext("/", x -> serve(x, port, page));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { server.stop(0); pool.shutdownNow(); }));
        server.start();
        System.out.println("Bear " + page + " | synthetic | http://127.0.0.1:" + port + "/");
    }
}
