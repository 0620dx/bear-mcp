package dev.bearmcp.lab;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.bearmcp.DemoSession;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Standalone HTTP adapter for synthetic data. Not MCP over HTTP. */
public final class ToolLab implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final Pattern TOOLS = Pattern.compile("/api/demo/([a-z]+)/tools(?:/([a-z_]+))?");
    private static final int LIMIT = 8192;
    private final HttpServer server;
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Map<String, DemoSession> sessions = new HashMap<>();

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("BEAR_LAB_PORT", "18080"));
        var lab = new ToolLab(port);
        Runtime.getRuntime().addShutdownHook(new Thread(lab::close));
        System.out.println("Bear MCP | synthetic fixtures only | http://127.0.0.1:" + lab.port() + "/");
    }

    ToolLab(int port) throws IOException {
        for (String profile : DemoSession.PROFILES) sessions.put(profile, new DemoSession(profile));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        server.setExecutor(workers);
        server.createContext("/", this::handle);
        server.start();
    }

    int port() { return server.getAddress().getPort(); }

    public void close() {
        server.stop(0);
        workers.shutdownNow();
    }

    private void handle(HttpExchange x) throws IOException {
        try (x) {
            var out = x.getResponseHeaders();
            out.set("Cache-Control", "no-store");
            out.set("X-Content-Type-Options", "nosniff");
            out.set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'none'");
            String host = x.getRequestHeaders().getFirst("Host");
            String origin = x.getRequestHeaders().getFirst("Origin");
            if (!("127.0.0.1:" + port()).equals(host) && !("localhost:" + port()).equals(host)
                    || origin != null && !origin.equals("http://" + host)) {
                error(x, 403, "LOCAL_ONLY");
                return;
            }
            String path = x.getRequestURI().getRawPath();
            var match = TOOLS.matcher(path);
            if (match.matches() && sessions.containsKey(match.group(1))) {
                var session = sessions.get(match.group(1));
                String tool = match.group(2);
                if (tool == null) {
                    if (method(x, "GET")) json(x, 200, Map.of("tools", session.tools(), "demo", true));
                } else if (method(x, "POST")) {
                    execute(x, session, tool);
                }
                return;
            }
            if (!method(x, "GET")) return;
            switch (path) {
                case "/api/health" -> json(x, 200, Map.of("status", "UP", "demo", true,
                        "profiles", DemoSession.PROFILES));
                case "/" -> asset(x, "index.html", "text/html");
                case "/lab.css" -> asset(x, "lab.css", "text/css");
                case "/lab.js" -> asset(x, "lab.js", "text/javascript");
                default -> error(x, 404, "NOT_FOUND");
            }
        }
    }

    private void execute(HttpExchange x, DemoSession session, String tool) throws IOException {
        String type = x.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            error(x, 415, "JSON_REQUIRED");
            return;
        }
        var body = x.getRequestBody().readNBytes(LIMIT + 1);
        if (body.length > LIMIT) {
            error(x, 413, "BODY_TOO_LARGE");
            return;
        }
        Map<String, Object> args;
        try {
            args = JSON.readValue(body, new TypeReference<>() {});
        } catch (IOException invalid) {
            error(x, 400, "INVALID_INPUT");
            return;
        }
        var result = session.call(tool, args);
        int status = switch ((String) result.getOrDefault("error", "OK")) {
            case "OK" -> 200;
            case "INVALID_INPUT" -> 400;
            case "FORBIDDEN" -> 403;
            case "NOT_FOUND" -> 404;
            default -> 503;
        };
        json(x, status, result);
    }

    private boolean method(HttpExchange x, String allowed) throws IOException {
        if (x.getRequestMethod().equals(allowed)) return true;
        x.getResponseHeaders().set("Allow", allowed);
        error(x, 405, "METHOD_NOT_ALLOWED");
        return false;
    }

    private void asset(HttpExchange x, String name, String type) throws IOException {
        try (var stream = ToolLab.class.getResourceAsStream("/lab/" + name)) {
            if (stream == null) error(x, 404, "NOT_FOUND");
            else send(x, 200, type, stream.readAllBytes());
        }
    }

    private void error(HttpExchange x, int status, String code) throws IOException {
        json(x, status, Map.of("error", code));
    }

    private void json(HttpExchange x, int status, Object result) throws IOException {
        send(x, status, "application/json", JSON.writeValueAsBytes(result));
    }

    private void send(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        x.sendResponseHeaders(status, body.length);
        x.getResponseBody().write(body);
    }
}
