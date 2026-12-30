package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;

/** Single-writer JSON fixture store. Every mutation replaces the entire catalog atomically. */
final class Catalog {
    static final Set<String> SOURCES=Set.of("/inventory","/inventory/v2");
    private static final String KEY = "[a-z][a-z0-9_]{0,47}";
    private static final Set<String> ALLOWED = Set.of("sellable","asOf","warehouseSku","region");
    record Tool(String name, String description, String siteKey, String skuKey, String audience,
                Map<String,String> fields, String status, String source) {
        Tool {
            if (source==null) source="/inventory";
            require(SOURCES.contains(source),400,"SOURCE_NOT_ALLOWED");
        }
        Tool(String name,String description,String siteKey,String skuKey,String audience,
             Map<String,String> fields,String status) {
            this(name,description,siteKey,skuKey,audience,fields,status,"/inventory");
        }
        Tool with(String next) { return new Tool(name,description,siteKey,skuKey,audience,fields,next,source); }
        boolean allows(String user) { return user.equals("owner") || audience.equals("both") || audience.equals(user); }
        boolean live() { return status.equals("LIVE"); }
        Object schema(String site) {
            return Map.of("name",name,"description",description,"inputSchema",Map.of(
                    "type","object","additionalProperties",false,"required",List.of(siteKey,skuKey),
                    "properties",Map.of(siteKey,Map.of("type","string","enum",List.of(site)),
                            skuKey,Map.of("type","string","pattern","^[A-Z0-9-]{1,32}$"))));
        }
        static Tool parse(JsonNode b) {
            if (b.has("source")) keys(b,"name","description","siteKey","skuKey","audience","fields","source");
            else keys(b,"name","description","siteKey","skuKey","audience","fields");
            String name = field(b,"name",KEY), description=field(b,"description","[^\\p{Cntrl}]{2,160}").trim();
            require(!name.startsWith("flow_") || !Flows.enabled(),400,"RESERVED_FLOW");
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
                    Map.copyOf(outputs),"DRAFT",b.has("source")?field(b,"source","/inventory(/v2)?"):"/inventory");
        }
    }

    record Sample(String sku,int expected) {}
    record Dependency(String kind,String name,String owner,String field) {}
    record Track(List<Tool> history,Tool candidate,String pilot,Sample sample,List<Dependency> uses,String revision) {
        static Track initial(Tool t) {
            return new Track(t.live()?List.of(t):List.of(),null,"",new Sample("B-100",24),List.of(),token());
        }
        Track advance(Tool live) {
            var versions=new ArrayList<>(history);
            if(live.live()) versions.add(live);
            return new Track(List.copyOf(versions),null,"",sample,uses,token());
        }
        Track stage(Tool next,String user) {
            return new Track(history,next,user,sample,uses,token());
        }
    }
    record State(String connection, Map<String,Tool> tools, Access.Policy policy,Map<String,Track> tracks, Library.Book book) {
        State {
            if (book==null) book=new Library.Book(Map.of());
            if (policy==null) policy=Access.Policy.initial();
            if (tracks==null) {
                var initial=new TreeMap<String,Track>();
                tools.forEach((k,v)->initial.put(k,Track.initial(v)));
                tracks=Map.copyOf(initial);
            }
        }
        Tool resolve(String name,String user) {
            var t=tracks.get(name);
            return t!=null && t.pilot().equals(user) ? t.candidate().with("LIVE") : tools.get(name);
        }
    }
    private volatile State state;
    private final Path path;

    Catalog(Path dir) throws IOException {
        path=dir.resolve("catalog.json");
        state = Files.exists(path) ? JSON.readValue(path.toFile(),State.class) : new State("",Map.of(),null,null,null);
        for (var e : state.tools().entrySet()) {
            Tool t = e.getValue();
            var node = JSON.valueToTree(t);
            ((com.fasterxml.jackson.databind.node.ObjectNode)node).remove("status");
            require(e.getKey().equals(Tool.parse(node).name()) &&
                    Set.of("LIVE","DRAFT","TESTED","OFF").contains(t.status()),500,"INVALID_STORE");
            var line=state.tracks().get(t.name());
            require(line!=null && (line.pilot().isEmpty() || (t.live() && line.candidate()!=null &&
                    line.candidate().status().equals("TESTED") && Set.of("lin","mei").contains(line.pilot()))),
                    500,"INVALID_STORE");
            var snapshots=new ArrayList<>(line.history());
            if (line.candidate()!=null) snapshots.add(line.candidate());
            for(var v:snapshots) {
                com.fasterxml.jackson.databind.node.ObjectNode config=JSON.valueToTree(v);
                config.remove("status");
                require(t.name().equals(Tool.parse(config).name()),500,"INVALID_STORE");
            }
            require(line.candidate()==null || t.audience().equals(line.candidate().audience()),500,"INVALID_STORE");
        }
    }

    State snapshot() { return state; }

    synchronized void connect(String name) throws IOException {
        require(name.matches("[\\p{L}0-9 _-]{2,40}"),400,"INVALID_CONNECTION");
        write(new State(name, state.tools(), state.policy().event("owner","CONNECT",name,"inventory.read"),state.tracks(),state.book()));
    }

    synchronized Tool change(Tool expected, Tool next) throws IOException {
        require(!state.connection().isEmpty(),409,"CONNECT_FIRST");
        var copy = new TreeMap<>(state.tools());
        if(expected==null)require(!next.name().startsWith("hub_"),400,"RESERVED_HUB");
        require(copy.get(next.name()) == expected,409,"STALE_TOOL");
        copy.put(next.name(),next);
        var policy=state.policy();
        if (next.status().equals("OFF")) policy=policy.retire(next.name());
        var tracks=new TreeMap<>(state.tracks());
        var line=tracks.get(next.name());
        tracks.put(next.name(),line==null?Track.initial(next):line.advance(next));
        write(new State(state.connection(),Collections.unmodifiableMap(copy),
                policy.event("owner",next.status(),next.name(),next.audience()),Map.copyOf(tracks),state.book()));
        return next;
    }
    synchronized void update(java.util.function.UnaryOperator<Access.Policy> operation) throws IOException {
        write(new State(state.connection(),state.tools(),operation.apply(state.policy()),state.tracks(),state.book()));
    }
    synchronized void insert(List<Tool> drafts) throws IOException {
        require(!state.connection().isBlank(),409,"CONNECT_FIRST");
        var tools=new TreeMap<>(state.tools());
        var tracks=new TreeMap<>(state.tracks());
        var policy=state.policy();
        for (var t:drafts) {
            require(!t.name().startsWith("hub_"),400,"RESERVED_HUB");
            require(tools.putIfAbsent(t.name(),t)==null,409,"NAME_EXISTS");
            tracks.put(t.name(),Track.initial(t));
            policy=policy.event("owner","DRAFT",t.name(),t.source());
        }
        write(new State(state.connection(),Collections.unmodifiableMap(tools),policy,Map.copyOf(tracks),state.book()));
    }

    synchronized void transition(String name, Track expected, Track next, Tool live, String action) throws IOException {
        require(state.tracks().get(name)==expected,409,"STALE_TOOL");
        var tracks=new TreeMap<>(state.tracks());
        tracks.put(name,next);
        var tools=new TreeMap<>(state.tools());
        if(live!=null) tools.put(name,live);
        var policy=state.policy().event("owner",action,name,"v"+next.history().size()+" "+next.pilot());
        write(new State(state.connection(),Collections.unmodifiableMap(tools),policy,Map.copyOf(tracks),state.book()));
    }

    synchronized void editLibrary(com.fasterxml.jackson.databind.node.ObjectNode request) throws IOException {
        var book=Library.edit(state,request);
        String id=request.path("id").asText();
        var policy=state.policy().event("owner","LIBRARY",id,
                request.path("action").asText()+" v"+book.entries().get(id).size());
        write(new State(state.connection(),state.tools(),policy,state.tracks(),book));
    }

    private void write(State next) throws IOException {
        Path tmp=path.resolveSibling("catalog.tmp");
        Files.write(tmp,JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(next));
        Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        state=next;
    }
}
