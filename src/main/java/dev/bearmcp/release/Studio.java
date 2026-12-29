package dev.bearmcp.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.bearmcp.release.Catalog.Tool;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static java.util.Map.of;

/** Local management + tool gateway for the independent ERP. No role selection in tool arguments. */
public final class Studio extends LocalApi {
    private static final Map<String,String> PINS = of("owner","7100","lin","7101","mei","7102");
    private final Source erp = new Source();
    private final Catalog catalog;
    private final Path audit;
    private final Map<String,Session> sessions = new ConcurrentHashMap<>();
    private record Client(Session session, String only) {
        boolean allows(String name) { return only.isEmpty() || only.equals(name); }
    }
    private final Map<String,Client> clients = new ConcurrentHashMap<>();

    private static final class Session {
        final String user;
        final long expires = System.currentTimeMillis() + 3600_000;
        volatile String grant = "";
        volatile boolean active = true;
        Session(String user) { this.user = user; }
        boolean admin() { return user.equals("owner"); }
        boolean valid() { return active && System.currentTimeMillis() < expires; }
    }

    Studio(Path dir) throws IOException {
        catalog = new Catalog(dir);
        audit = dir.resolve("calls.jsonl");
    }

    public static void main(String[] args) throws Exception {
        var dir = Files.createDirectories(Path.of(System.getenv().getOrDefault("BEAR_DATA",".bear-local")));
        try (var channel = FileChannel.open(dir.resolve("studio.lock"),StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("BEAR_DATA is already in use");
            new Studio(dir).listen(port("BEAR_STUDIO_PORT",18081),"studio");
            new java.util.concurrent.CountDownLatch(1).await();
        }
    }

    private void unbind(Session s) {
        String ticket = s.grant;
        s.grant = "";
        clients.values().removeIf(v -> v.session() == s);
        erp.unlink(ticket);
    }

    private synchronized void record(Object event) throws IOException {
        Files.writeString(audit,JSON.writeValueAsString(event) + "\n",StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private synchronized Object history(String id) throws IOException {
        var entries = new ArrayDeque<Object>();
        if (Files.exists(audit)) {
            try (var lines = Files.newBufferedReader(audit)) {
                for (String line; (line = lines.readLine()) != null;) {
                    var item = JSON.readTree(line);
                    if (!id.isEmpty() && item.path("traceId").asText().equals(id)) return item;
                    if (entries.size() >= 60) entries.removeLast();
                    entries.addFirst(item);
                }
            }
        }
        require(id.isEmpty(),404,"TRACE_NOT_FOUND");
        return of("entries",entries);
    }

    private Reply execute(Session session, String name, ObjectNode args, boolean preview, Client client) throws IOException {
        String trace = token(), site = "-", outcome = "INTERNAL";
        long start = System.nanoTime();
        try {
            Tool t = catalog.snapshot().tools().get(name);
            require(t != null,404,"NOT_FOUND");
            if (preview) {
                require(session.admin(),403,"ADMIN_REQUIRED");
                require(!t.live(),409,"ALREADY_LIVE");
            } else {
                require(t.live(),403,"NOT_PUBLISHED");
                require(t.allows(session.user),403,"PLATFORM_DENIED");
                require(client == null || client.allows(name),403,"CLIENT_DENIED");
            }
            keys(args,t.siteKey(),t.skuKey());
            site = field(args,t.siteKey(),"SA|QA");
            String sku = field(args,t.skuKey(),"[A-Z0-9-]{1,32}");
            String ticket = session.grant;
            require(site.equals(erp.scope(session.user, ticket)),403,"SITE_DENIED");
            var raw = erp.inventory(ticket,site,sku);
            require(session.valid() && session.grant.equals(ticket),403,"BIND_REQUIRED");
            require(catalog.snapshot().tools().get(name) == t,409,"STALE_TOOL");
            var data = JSON.createObjectNode();
            t.fields().forEach((key,alias) -> data.set(alias,raw.get(key)));
            if (preview && !t.status().equals("TESTED")) catalog.change(t,t.with("TESTED"));
            outcome = "OK";
            return new Reply(200,of("data",data,"traceId",trace,"simulated",true));
        } catch (Failure e) {
            outcome = e.code;
            return new Reply(e.status,of("error",outcome,"traceId",trace));
        } finally {
            record(of("traceId",trace,"at",Instant.now().toString(),"user",session.user,"site",site,
                    "tool",name,"status",outcome,"elapsedMs",(System.nanoTime()-start)/1_000_000,
                    "channel",preview ? "PREVIEW" : client != null ? "MCP" : "HTTP"));
        }
    }

    @Override Object route(String method,String path,ObjectNode b,String auth) throws Exception {
        String op = method + " " + path;
        if (op.equals("GET /health")) return of("service","bear-studio","erp",erp.base);
        if (op.equals("POST /api/login")) {
            keys(b,"user","pin");
            String user = b.path("user").asText();
            require(PINS.containsKey(user) && PINS.get(user).equals(b.path("pin").textValue()),401,"LOGIN_FAILED");
            sessions.values().removeIf(v -> !v.valid());
            clients.values().removeIf(v -> !v.session().valid());
            String sessionId = token();
            sessions.put(sessionId,new Session(user));
            return of("session",sessionId,"user",user);
        }

        Client client = clients.get(auth);
        Session s = client != null ? client.session() : sessions.get(auth);
        require(s != null && s.valid(),401,"LOGIN_REQUIRED");
        if (op.equals("GET /api/tools")) {
            List<Object> available = new ArrayList<>();
            try {
                String site = erp.scope(s.user,s.grant);
                for (Tool t : catalog.snapshot().tools().values()) {
                    if (t.live() && t.allows(s.user) && (client == null || client.allows(t.name()))) {
                        available.add(t.schema(site));
                    }
                }
                return of("tools",available,"site",site);
            } catch (Failure e) {
                return of("tools",List.of(),"reason",e.code);
            }
        }
        if (method.equals("POST") && path.matches("/api/tools/[a-z][a-z0-9_]{0,47}")) {
            return execute(s,path.substring("/api/tools/".length()),b,false,client);
        }
        require(client == null,403,"TOOL_ONLY");
        switch (op) {
            case "POST /api/bind":
                keys(b,"code");
                String grant = erp.exchange(s.user,field(b,"code","[a-f0-9-]{36}"));
                synchronized(s) {
                    unbind(s);
                    s.grant = grant;
                }
                return of("bound",true);
            case "POST /api/unbind":
            case "POST /api/logout":
                synchronized(s) {
                    if (path.endsWith("logout")) {
                        s.active=false;
                        sessions.remove(auth);
                    }
                    unbind(s);
                }
                return of("bound",false);
            case "POST /api/client":
                synchronized(s) {
                    erp.scope(s.user,s.grant);
                    String only = "";
                    if (!b.isEmpty()) {
                        keys(b,"only");
                        only = field(b,"only","[a-z][a-z0-9_]{0,47}");
                        var selected = catalog.snapshot().tools().get(only);
                        require(selected != null && selected.live() && selected.allows(s.user),403,"PLATFORM_DENIED");
                    }
                    String clientToken = token();
                    clients.put(clientToken,new Client(s,only));
                    return of("ticket",clientToken);
                }
            case "GET /api/me":
                return of("user",s.user,"bound",!s.grant.isEmpty(),"erp",erp.base);
        }
        require(s.admin(),403,"ADMIN_REQUIRED");
        if (method.equals("GET") && path.matches("/api/audit/[a-f0-9-]{36}")) {
            return history(path.substring("/api/audit/".length()));
        }
        switch (op) {
            case "GET /api/audit": return history("");
            case "GET /api/catalog": return catalog.snapshot();
            case "POST /api/connect":
                keys(b,"name","endpoint");
                require(b.path("endpoint").asText().equals(erp.base + "/inventory"),400,"SOURCE_NOT_ALLOWED");
                erp.check();
                erp.scope(s.user,s.grant);
                catalog.connect(b.path("name").asText());
                return of("verified",true,"action","inventory.read");
            case "POST /api/drafts":
                Tool draft = Tool.parse(b);
                Tool old = catalog.snapshot().tools().get(draft.name());
                require(old == null || !old.live(),409,"DISABLE_FIRST");
                return catalog.change(old,draft);
            case "POST /api/preview":
                keys(b,"name","arguments");
                require(b.get("arguments").isObject(),400,"INVALID_INPUT");
                return execute(s,field(b,"name","[a-z][a-z0-9_]{0,47}"),(ObjectNode)b.get("arguments"),true,null);
            case "POST /api/publish":
            case "POST /api/disable":
                keys(b,"name");
                Tool current = catalog.snapshot().tools().get(b.path("name").asText());
                require(current != null,404,"NOT_FOUND");
                if (path.endsWith("publish")) {
                    erp.scope(s.user,s.grant);
                    require(current.status().equals("TESTED"),409,"PREVIEW_FIRST");
                    return catalog.change(current,current.with("LIVE"));
                }
                require(current.live(),409,"NOT_PUBLISHED");
                return catalog.change(current,current.with("OFF"));
            default: throw new Failure(404,"NOT_FOUND");
        }
    }
}
