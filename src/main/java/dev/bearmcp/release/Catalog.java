package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;

/** Single-writer JSON fixture store. Every mutation replaces the entire catalog atomically. */
final class Catalog {
    private static final String KEY = "[a-z][a-z0-9_]{0,47}";
    private static final Set<String> ALLOWED = Set.of("sellable","asOf","warehouseSku","region");
    record Tool(String name, String description, String siteKey, String skuKey, String audience,
                Map<String,String> fields, String status) {
        Tool with(String next) { return new Tool(name,description,siteKey,skuKey,audience,fields,next); }
        boolean allows(String user) { return user.equals("owner") || audience.equals("both") || audience.equals(user); }
        boolean live() { return status.equals("LIVE"); }
        Object schema(String site) {
            return Map.of("name",name,"description",description,"inputSchema",Map.of(
                    "type","object","additionalProperties",false,"required",List.of(siteKey,skuKey),
                    "properties",Map.of(siteKey,Map.of("type","string","enum",List.of(site)),
                            skuKey,Map.of("type","string","pattern","^[A-Z0-9-]{1,32}$"))));
        }
        static Tool parse(JsonNode b) {
            keys(b,"name","description","siteKey","skuKey","audience","fields");
            String name = field(b,"name",KEY), description=field(b,"description","[^\\p{Cntrl}]{2,160}").trim();
            String site = field(b,"siteKey",KEY), sku=field(b,"skuKey",KEY);
            require(!site.equals(sku) && description.length() >= 2,400,"INVALID_MAPPING");
            require(b.path("fields").isObject(),400,"INVALID_MAPPING");
            Map<String,String> outputs = new LinkedHashMap<>();
            b.get("fields").properties().forEach(e -> {
                require(ALLOWED.contains(e.getKey()) && e.getValue().isTextual()
                        && e.getValue().asText().matches(KEY) && !outputs.containsValue(e.getValue().asText()),
                        400,"INVALID_MAPPING");
                outputs.put(e.getKey(),e.getValue().asText());
            });
            require(outputs.containsKey("sellable") && outputs.containsKey("asOf"),400,"INVALID_MAPPING");
            return new Tool(name,description,site,sku,field(b,"audience","lin|mei|both|warehouse|approval"),
                    Map.copyOf(outputs),"DRAFT");
        }
    }

    record State(String connection, Map<String,Tool> tools, Access.Policy policy) {
        State {
            if (policy==null) policy=Access.Policy.initial();
        }
    }
    private volatile State state;
    private final Path path;

    Catalog(Path dir) throws IOException {
        path=dir.resolve("catalog.json");
        state = Files.exists(path) ? JSON.readValue(path.toFile(),State.class) : new State("",Map.of(),null);
        for (var e : state.tools().entrySet()) {
            Tool t = e.getValue();
            var node = JSON.valueToTree(t);
            ((com.fasterxml.jackson.databind.node.ObjectNode)node).remove("status");
            require(e.getKey().equals(Tool.parse(node).name()) &&
                    Set.of("LIVE","DRAFT","TESTED","OFF").contains(t.status()),500,"INVALID_STORE");
        }
    }

    State snapshot() { return state; }

    synchronized void connect(String name) throws IOException {
        require(name.matches("[\\p{L}0-9 _-]{2,40}"),400,"INVALID_CONNECTION");
        write(new State(name, state.tools(), state.policy().event("owner","CONNECT",name,"inventory.read")));
    }

    synchronized Tool change(Tool expected, Tool next) throws IOException {
        require(!state.connection().isEmpty(),409,"CONNECT_FIRST");
        var copy = new TreeMap<>(state.tools());
        require(copy.get(next.name()) == expected,409,"STALE_TOOL");
        copy.put(next.name(),next);
        var policy=state.policy();
        if (next.status().equals("OFF")) policy=policy.retire(next.name());
        write(new State(state.connection(),Collections.unmodifiableMap(copy),
                policy.event("owner",next.status(),next.name(),next.audience())));
        return next;
    }
    synchronized void update(java.util.function.UnaryOperator<Access.Policy> operation) throws IOException {
        write(new State(state.connection(),state.tools(),operation.apply(state.policy())));
    }
    private void write(State next) throws IOException {
        Path tmp=path.resolveSibling("catalog.tmp");
        Files.write(tmp,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(next));
        Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        state=next;
    }
}
