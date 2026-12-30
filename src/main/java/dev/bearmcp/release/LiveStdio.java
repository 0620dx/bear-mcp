package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import static java.util.Map.of;
import static dev.bearmcp.release.LocalApi.*;

/** Small tools-only stdio adapter. No local registry or cached authorization decisions. */
public final class LiveStdio {
    private final HttpClient http = HttpClient.newHttpClient();
    private final String base = "http://127.0.0.1:" + port("BEAR_STUDIO_PORT",18081) + "/api/tools";
    private final String ticket = System.getenv().getOrDefault("BEAR_TOOL_TICKET","");
    private String version = "";
    private boolean initialized;

    private JsonNode fetch(String path, JsonNode args) throws Exception {
        var req = HttpRequest.newBuilder(URI.create(base+path)).timeout(Duration.ofSeconds(path.startsWith("/hub_") ? 40 : 5))
                .header("Authorization","Bearer "+ticket);
        if (args != null) req.header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(args)));
        return JSON.readTree(http.send(req.build(), HttpResponse.BodyHandlers.ofByteArray()).body());
    }

    private Object rpc(JsonNode msg) throws Exception {
        String method=msg.path("method").asText();
        var params=msg.path("params");
        if (method.equals("ping")) return of();
        if (method.equals("initialize") && version.isEmpty()) {
            String requested=params.path("protocolVersion").asText();
            version=Set.of("2024-11-05","2025-03-26","2025-06-18").contains(requested) ? requested : "2025-06-18";
            return of("protocolVersion",version,"capabilities",of("tools",of("listChanged",false)),
                    "serverInfo",of("name","bear-live","version","0.2.0"));
        }
        require(initialized,-32600,"Not initialized");
        if (method.equals("tools/list")) {
            var catalog=fetch("",null);
            require(catalog.path("tools").isArray(),-32001,"Session unavailable");
            return of("tools",catalog.get("tools"));
        }
        if (method.equals("tools/call")) {
            String name=params.path("name").asText();
            require(name.matches("[a-z][a-z0-9_]{0,47}") && params.path("arguments").isObject(),
                    -32602,"Invalid parameters");
            var data=fetch("/"+name, params.get("arguments"));
            var result=new HashMap<String,Object>();
            result.put("isError",data.has("error"));
            result.put("content",List.of(of("type","text","text",JSON.writeValueAsString(data))));
            if (version.equals("2025-06-18")) result.put("structuredContent",data);
            return result;
        }
        throw new Failure(-32601,"Method not found");
    }

    private ObjectNode respond(String line) {
        var reply=JSON.createObjectNode().put("jsonrpc","2.0").putNull("id");
        try {
            JsonNode msg;
            try { msg=JSON.readTree(line); }
            catch (IOException e) { throw new Failure(-32700,"Parse error"); }
            require(msg.isObject() && "2.0".equals(msg.path("jsonrpc").asText()) && msg.path("method").isTextual(),
                    -32600,"Invalid request");
            if (!msg.has("id")) {
                if (!version.isEmpty() && msg.get("method").asText().equals("notifications/initialized")) initialized=true;
                return null;
            }
            require(msg.get("id").isIntegralNumber() || msg.get("id").isTextual(),-32600,"Invalid id");
            reply.set("id",msg.get("id"));
            reply.set("result",JSON.valueToTree(rpc(msg)));
        } catch (Failure e) {
            reply.putObject("error").put("code",e.status).put("message",e.code);
        } catch (Exception e) {
            reply.putObject("error").put("code",-32603).put("message","Studio unavailable");
        }
        return reply;
    }

    public static void main(String[] args) throws IOException {
        var bridge=new LiveStdio();
        if (!bridge.ticket.matches("[a-f0-9-]{36}")) throw new IOException("Set BEAR_TOOL_TICKET");
        var input = new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
        var out = new PrintWriter(System.out,true,StandardCharsets.UTF_8);
        for (String line; (line=input.readLine()) != null;) {
            var result=bridge.respond(line);
            if (result != null) out.println(result);
        }
    }
}
