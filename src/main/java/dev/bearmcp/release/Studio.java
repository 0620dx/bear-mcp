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
    private final Flows flows;
    private final AuditLog audit;
    private final ToolHub hub;
    private final Map<String,Session> sessions = new ConcurrentHashMap<>();
    private final CallBudget budget = new CallBudget(Integer.parseInt(System.getenv().getOrDefault("BEAR_CALLS_PER_MINUTE","30")));
    private record Client(Session session, String only, String id, long until) {
        boolean valid() { return session.valid() && System.currentTimeMillis()<until; }
        boolean allows(String name) { return only.isEmpty() || only.equals(name); }
    }
    private final Map<String,Client> clients = new ConcurrentHashMap<>();

    private static final class Session {
        final String user;
        final long expires;
        volatile String grant = "";
        volatile ApiLab.Receipt receipt;
        volatile boolean active = true;
        Session(String user) {
            this.user=user;
            expires=System.currentTimeMillis()+(user.equals("watch")?7*86400_000L:3600_000L);
        }
        boolean admin() { return user.equals("owner"); }
        boolean valid() { return active && System.currentTimeMillis() < expires; }
    }

    Studio(Path dir) throws IOException {
        catalog = new Catalog(dir);
        flows=Flows.enabled()?new Flows(dir):null;
        audit = new AuditLog(dir);
        hub="1".equals(System.getenv("BEAR_CONSOLE"))?new ToolHub(dir,erp):null;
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
        s.receipt=null;
        clients.values().removeIf(v -> v.session() == s);
        erp.unlink(ticket);
    }

    private boolean dependsOn(Client client,String tool) {
        var plan=flows==null?null:flows.plan(client.only());
        return plan!=null && plan.tool().equals(tool);
    }

    private boolean permits(Session s, Client client, Tool tool, String site) {
        return s.valid() && tool.live() && (client==null ||
                (client.valid() && client.allows(tool.name()) && clients.containsValue(client)))
                && catalog.snapshot().policy().permittedUntil(tool,s.user,site,System.currentTimeMillis())>0;
    }

    // Caller holds the session lock. Do not contact the ERP while holding the catalog lock.
    private Object issue(Session s, String site, ObjectNode b) throws IOException {
        synchronized (catalog) {
            require(s.valid(),401,"LOGIN_REQUIRED");
            int minutes=b.has("minutes")?Access.minutes(b):60;
            long now=System.currentTimeMillis();
            long until=Math.min(s.expires,now+minutes*60_000L);
            String only = "";
            if (!b.isEmpty()) {
                if(b.has("minutes")) keys(b,"only","minutes");
                else keys(b,"only");
                only = field(b,"only","[a-z][a-z0-9_]{0,47}");
                var state=catalog.snapshot();
                var flow=flows!=null?flows.plan(only):null;
                if(flow!=null)require(new Runner(s,null,site).allows(flow),403,"PLATFORM_DENIED");
                var spec=hub==null?null:hub.find(only);
                if(hub!=null && only.equals(ApiLab.BUILDER)){
                    require(s.admin() && minutes<=15,403,"ADMIN_REQUIRED");
                }else if(spec!=null)require(hub.visible(spec,s.user,site) &&
                        ApiLab.allowed(spec.source(),erp.permissions(s.user,s.grant)),403,"PLATFORM_DENIED");
                else{
                    var selected=state.tools().get(flow==null?only:flow.tool());
                    require(selected!=null && selected.live(),403,"PLATFORM_DENIED");
                    until=Math.min(until,state.policy().permittedUntil(selected,s.user,site,now));
                    require(until>now,403,"PLATFORM_DENIED");
                }
            }
            String clientToken = token();
            var next=new Client(s,only,token(),until);
            catalog.update(p->p.event(s.user,"CLIENT_CREATE",next.only().isEmpty()?"*":next.only(),next.id()));
            clients.put(clientToken,next);
            return of("ticket",clientToken,"id",next.id(),"until",next.until());
        }
    }

    private Object access(Session s) {
        var snapshot=catalog.snapshot();
        var policy=snapshot.policy();
        var requests=policy.applications().stream().filter(a->s.admin() || a.user().equals(s.user))
                .map(a->a.next(a.effective(System.currentTimeMillis()),a.until(),a.note())).toList();
        var issued=clients.values().stream().filter(c->c.valid() && (s.admin() || c.session().user.equals(s.user)))
                .map(c->of("user",c.session().user,"only",c.only(),"id",c.id(),"until",c.until())).toList();
        List<String> tools=List.of();
        if (!s.admin()) {
            try {
                var site=erp.scope(s.user,s.grant);
                tools=snapshot.tools().values().stream().filter(t->t.live() && t.audience().equals("approval"))
                        .map(Tool::name).filter(name->requests.stream().noneMatch(a->a.site().equals(site)
                                && a.tool().equals(name) && Set.of("PENDING","APPROVED").contains(a.state()))).toList();
            } catch (Failure ignored) { /* Keep history visible, but offer no new requests. */ }
        }
        return of("applications",requests,"requestable",tools,"clients",issued,
                "roles",s.admin()?policy.roles():of(s.user,policy.roles().get(s.user)),
                "changes",s.admin()?policy.events():List.of());
    }

    private Object monitor(Session s) throws IOException {
        String network="OK", binding="OK";
        boolean retired=false;
        try { retired=erp.check(); } catch(Failure e) { network=e.code; }
        if (network.equals("OK")) {
            try { erp.scope(s.user,s.grant); } catch(Failure e) { binding=e.code; }
        } else binding="UNKNOWN";
        var counts=new TreeMap<String,Integer>();
        var recent=JSON.valueToTree(audit.read("")).path("entries");
        for(var entry:recent) {
            String code=entry.path("status").asText();
            String category=switch(code) {
                case "OK" -> "success";
                case "BUSY","RATE_LIMIT" -> "limited";
                case "ERP_TIMEOUT" -> "timeout";
                case "SOURCE_RETIRED","ERP_ERROR","ERP_UNAVAILABLE","ERP_SCHEMA" -> "upstream";
                case "PLATFORM_DENIED","CLIENT_DENIED","ERP_DENIED","ERP_REVOKED","BIND_REQUIRED",
                        "SITE_DENIED","ERP_SITE_DENIED","NOT_PUBLISHED" -> "denied";
                default -> "other";
            };
            counts.merge(category,1,Integer::sum);
        }
        var state=catalog.snapshot();
        var affected=state.tools().values().stream().filter(Tool::live).map(Tool::name).toList();
        var legacy=affected.stream().filter(n->state.tools().get(n).source().equals("/inventory") ||
                (!state.tracks().get(n).pilot().isBlank() && state.tracks().get(n).candidate().source().equals("/inventory"))).toList();
        return of("network",network,"binding",binding,"tools",affected,"counts",counts,
                "samples",recent.size(),"perMinute",budget.limit,"parallel",2,"retired",retired,"blocked",retired?legacy:List.of());
    }

    private Reply execute(Session session, String name, ObjectNode args, boolean preview, Client client) throws IOException {
        String trace = token(), site = "-", outcome = "INTERNAL";
        long start = System.nanoTime();
        boolean entered=false;
        String version="-";
        try {
            budget.enter(session.user,System.currentTimeMillis());
            entered=true;
            var snapshot=catalog.snapshot();
            Tool t = preview?snapshot.tools().get(name):snapshot.resolve(name,session.user);
            require(t != null,404,"NOT_FOUND");
            var track=snapshot.tracks().get(name);
            version=preview?"draft":track.pilot().equals(session.user)?"pilot":"v"+track.history().size();
            if (preview) {
                require(session.admin(),403,"ADMIN_REQUIRED");
                require(!t.live(),409,"ALREADY_LIVE");
            } else {
                require(t.live(),403,"NOT_PUBLISHED");
                require(client == null || client.allows(name),403,"CLIENT_DENIED");
            }
            keys(args,t.siteKey(),t.skuKey());
            site = field(args,t.siteKey(),"SA|QA");
            String sku = field(args,t.skuKey(),"[A-Z0-9-]{1,32}");
            String ticket = session.grant;
            require(site.equals(erp.scope(session.user, ticket)),403,"SITE_DENIED");
            if (!preview) require(permits(session,client,t,site),403,"PLATFORM_DENIED");
            var raw = erp.inventory(ticket,site,sku,t.source());
            require(session.valid() && session.grant.equals(ticket),403,"BIND_REQUIRED");
            var after=catalog.snapshot();
            require(after.tools().get(name)==snapshot.tools().get(name) &&
                    (preview || t.equals(after.resolve(name,session.user))),409,"STALE_TOOL");
            if (!preview) require(permits(session,client,t,site),403,"PLATFORM_DENIED");
            var data = JSON.createObjectNode();
            t.fields().forEach((key,alias) -> data.set(alias,raw.get(key)));
            if (preview && !t.status().equals("TESTED")) catalog.change(t,t.with("TESTED"));
            outcome = "OK";
            return new Reply(200,of("data",data,"traceId",trace,"simulated",true));
        } catch (Failure e) {
            outcome = e.code;
            return new Reply(e.status,of("error",outcome,"traceId",trace));
        } finally {
            if(entered) budget.leave(session.user);
            audit.append(of("traceId",trace,"at",Instant.now().toString(),"user",session.user,"site",site,
                    "tool",name,"status",outcome,"elapsedMs",(System.nanoTime()-start)/1_000_000,
                    "version",version,"channel",preview ? "PREVIEW" : client != null ? "MCP" : "HTTP"));
        }
    }

    private Object probe(Session s,Tool tool,Catalog.Sample sample) throws IOException {
        String trace=token(), outcome="INTERNAL", site="-";
        long start=System.nanoTime();
        boolean entered=false;
        try {
            budget.enter(s.user,System.currentTimeMillis());
            entered=true;
            String grant=s.grant;
            site=erp.scope(s.user,grant);
            require(site.equals("SA"),403,"SITE_DENIED");
            var raw=erp.inventory(grant,site,sample.sku(),tool.source());
            require(s.valid() && s.grant.equals(grant),403,"BIND_REQUIRED");
            var data=JSON.createObjectNode();
            tool.fields().forEach((key,alias)->data.set(alias,raw.get(key)));
            require(data.path(tool.fields().get("sellable")).asInt(-1)==sample.expected(),409,"SAMPLE_MISMATCH");
            outcome="OK";
            return of("data",data,"traceId",trace,"source",tool.source());
        } catch(Failure e) {
            outcome=e.code;
            throw e;
        } finally {
            if(entered) budget.leave(s.user);
            audit.append(of("traceId",trace,"at",Instant.now().toString(),"user",s.user,"site",site,
                    "tool",tool.name(),"status",outcome,"elapsedMs",(System.nanoTime()-start)/1_000_000,
                    "channel","REGRESSION"));
        }
    }

    private Object library(Session s,String op,ObjectNode b) throws IOException {
        String grant=s.grant;
        String site=erp.scope(s.user,grant);
        require(s.valid() && grant.equals(s.grant),403,"BIND_REQUIRED");
        if(op.equals("POST /api/library")) {
            require(s.admin(),403,"ADMIN_REQUIRED");
            catalog.editLibrary(b);
            return of("saved",true);
        }
        var state=catalog.snapshot();
        java.util.function.Predicate<Tool> allowed=t->permits(s,null,t,site);
        if(op.equals("GET /api/library")) return Library.list(state,s.user,site,allowed);
        var item=Library.resolve(state,b,s.user,allowed);
        var tool=state.resolve(item.tool(),s.user);
        Object result;
        if(op.equals("POST /api/download")) {
            keys(b,"id","version");
            result=Library.download(item,tool);
        } else {
            result=Library.run(item,tool,site,b,args->{
                require(s.valid() && s.grant.equals(grant),403,"BIND_REQUIRED");
                Library.resolve(catalog.snapshot(),b,s.user,allowed);
                return execute(s,item.tool(),args,false,null);
            });
        }
        require(s.valid() && grant.equals(s.grant),403,"BIND_REQUIRED");
        Library.resolve(catalog.snapshot(),b,s.user,allowed);
        return result;
    }

    private final class Runner implements Flows.Actor {
        private final Session session;
        private final Client client;
        private final String grant;
        private final String boundSite;
        Runner(Session s,Client c,String site) {
            session=s;client=c;grant=s.grant;
            boundSite=site==null?site():site;
        }
        public String user(){return session.user;}
        public String site(){
            require(session.valid() && session.grant.equals(grant),403,"BIND_REQUIRED");
            return erp.scope(user(),grant);
        }
        public boolean allows(Flows.Plan p) {
            var state=catalog.snapshot();
            var t=state.tools().get(p.tool());
            var track=state.tracks().get(p.tool());
            if(t==null || !t.live() || track.history().size()!=p.version() || track.pilot().equals(user()))return false;
            if(client!=null && (!client.valid() || !client.allows(p.name()) || !clients.containsValue(client)))return false;
            return session.valid() && session.grant.equals(grant) && !grant.isEmpty() &&
                    state.policy().permittedUntil(t,user(),boundSite,System.currentTimeMillis())>0;
        }
        public Reply read(Flows.Plan p,String sku) throws IOException {
            String site=site();
            require(allows(p),403,"PLATFORM_DENIED");
            var t=catalog.snapshot().tools().get(p.tool());
            var reply=execute(session,t.name(),JSON.createObjectNode().put(t.siteKey(),site).put(t.skuKey(),sku),false,null);
            if(reply.status()!=200)return reply;
            require(allows(p),403,"PLATFORM_DENIED");
            var data=JSON.valueToTree(reply.value());
            var result=data.path("data");
            return new Reply(200,of("traceId",data.get("traceId"),"quantity",result.get(t.fields().get("sellable")),
                    "asOf",result.get(t.fields().get("asOf"))));
        }
        public Flows.Actor service(){
            require(session.admin() && site().equals("SA"),403,"ADMIN_REQUIRED");
            var s=new Session("watch");
            s.grant=erp.watch(grant);
            return new Runner(s,null,null);
        }
        public void close(){session.active=false;unbind(session);}
    }

    private Reply probeApi(Session s,Client client,ObjectNode b,boolean create) throws IOException {
        String trace=token(),grant=s.grant,site="-",outcome="INTERNAL",source="-";
        long started=System.nanoTime();
        boolean entered=false;
        var report=JSON.createObjectNode().put("traceId",trace);
        try{
            require(s.admin(),403,"ADMIN_REQUIRED");
            if(create){
                if(b.has("arguments"))keys(b,"url","name","description","arguments");
                else keys(b,"url","name","description");
            }else{
                keys(b,"url","arguments","auth");
                s.receipt=null;
            }
            budget.enter(s.user,System.currentTimeMillis());
            entered=true;
            var ep=ApiLab.resolve(hub.sources,b);
            source=ep.id();
            var args=b.has("arguments")?ApiLab.parameters(ep,b.get("arguments")):ep.inputs();
            boolean auth=create || field(b,"auth","bound|none").equals("bound");
            site=erp.scope(s.user,grant);
            require(ep.matches(site),403,"SITE_DENIED");
            report.set("request",ApiLab.request(ep,site,args,auth));
            long sent=System.nanoTime();
            try{
                var response=hub.sources.query(ep,auth?grant:"",site,args,status->report.put("httpStatus",status));
                report.set("response",ApiLab.safeResponse(ep,response));
            }finally{report.put("elapsedMs",(System.nanoTime()-sent)/1_000_000);}
            var rights=erp.permissions(s.user,grant);
            require(site.equals(rights.site()) && ApiLab.allowed(source,rights),403,"ERP_ACTION_DENIED");
            synchronized(s){
                require(s.valid()&&s.grant.equals(grant),403,"BIND_REQUIRED");
                if(create){
                    require(client!=null&&client.valid()&&clients.containsValue(client),403,"CLIENT_DENIED");
                    synchronized(catalog){
                        var draft=ApiLab.draft(ep,b);
                        require(!catalog.snapshot().tools().containsKey(draft.path("name").asText()),409,"NAME_EXISTS");
                        var created=hub.save(draft,ep.stamp());
                        catalog.update(policy->policy.event(s.user,"DRAFT",created.name(),"MCP · "+ep.id()));
                        report.remove("response");
                        report.put("name",created.name()).put("status","DRAFT").put("audience","owner");
                    }
                }else s.receipt=new ApiLab.Receipt(ep.stamp(),grant,System.currentTimeMillis()+600_000);
            }
            outcome="OK";
            return new Reply(200,report.put("ok",true));
        }catch(Failure e){
            outcome=e.code;
            report.remove("response");
            report.put("ok",false).put("error",outcome);
            // 401 here belongs to the upstream request, not to the browser login.
            return new Reply(e.status==401?403:e.status,report);
        }finally{
            if(entered)budget.leave(s.user);
            audit.append(of("traceId",trace,"at",Instant.now().toString(),"user",s.user,"site",site,
                    "tool",create?ApiLab.BUILDER:"GET "+source,"status",outcome,
                    "elapsedMs",(System.nanoTime()-started)/1_000_000,"version","-","channel",create?"MCP":"PROBE"));
        }
    }

    private Reply runHub(Session s,Client client,ToolHub.Spec spec,ObjectNode arguments,boolean test) throws IOException {
        String trace=token(),site="-",status="INTERNAL",runId="",workflowId="";
        long start=System.nanoTime();
        boolean entered=false;
        try{
            String grant=s.grant;
            budget.enter(s.user,System.currentTimeMillis());
            entered=true;
            if(!test){
                require(spec.live(),403,"NOT_PUBLISHED");
                require(client==null||client.allows(spec.name()),403,"CLIENT_DENIED");
                require(spec.allows(s.user),403,"PLATFORM_DENIED");
            }
            site=erp.scope(s.user,grant);
            var result=hub.invoke(spec,arguments,site,grant);
            runId=result.path("runId").asText();
            workflowId=result.path("workflowId").asText();
            var rights=erp.permissions(s.user,grant);
            require(s.valid() && grant.equals(s.grant) && site.equals(rights.site()),403,"BIND_REQUIRED");
            require(ApiLab.allowed(spec.source(),rights),403,"ERP_ACTION_DENIED");
            require(client==null || (client.valid() && clients.containsValue(client)),403,"CLIENT_DENIED");
            require(hub.find(spec.name())==spec,409,"STALE_TOOL");
            if(test)hub.transition(spec,"TESTED");
            status="OK";
            return new Reply(200,result.put("traceId",trace));
        }catch(Failure e){
            status=e.code;
            return new Reply(e.status,of("traceId",trace,"error",status));
        }finally{
            if(entered)budget.leave(s.user);
            var record=new HashMap<String,Object>(of("traceId",trace,"at",Instant.now().toString(),"user",s.user,
                    "tool",spec.name(),"site",site,"status",status,"version",spec.revision().substring(0,8),
                    "elapsedMs",(System.nanoTime()-start)/1_000_000,"channel",test?"PREVIEW":client==null?"HTTP":"MCP"));
            if(!runId.isEmpty()){record.put("runId",runId);record.put("workflowId",workflowId);}
            audit.append(record);
        }
    }

    private Object manageHub(Session s,String op,ObjectNode body) throws IOException {
        if(op.equals("GET /api/hub")){
            var rights=erp.permissions(s.user,s.grant);
            String site=rights.site();
            var items=new ArrayList<Object>();
            for(var spec:hub.list()){
                if(s.admin())items.add(spec);
                else if(hub.visible(spec,s.user,site)&&ApiLab.allowed(spec.source(),rights))
                    items.add(of("name",spec.name(),"description",spec.description(),"status","LIVE",
                            "inputs",spec.inputs(),"source",spec.source(),
                            "examples",spec.source().startsWith("local_")?of():hub.sources.get(spec.source()).inputs()));
            }
            return of("items",items,"sources",s.admin()?hub.sources.all():List.of(),
                    "sample",s.admin()?hub.sources.sample:of(),
                    "runner",BrowserReplay.configured(),"site",site);
        }
        require(s.admin(),403,"ADMIN_REQUIRED");
        if(op.equals("POST /api/hub/probe"))return probeApi(s,null,body,false);
        if(op.equals("POST /api/hub/inspect")){
            keys(body,"recording");
            erp.scope(s.user,s.grant);
            var normalized=HubSources.normalize(body.path("recording"));
            return hub.sources.all().stream().filter(ep->normalized.equals(ep.recording()))
                    .findFirst().orElseThrow(()->new Failure(400,"RECORDING_MISMATCH"));
        }
        if(op.equals("POST /api/hub/test")){
            keys(body,"name","revision","arguments");
            require(body.path("arguments").isObject(),400,"INVALID_INPUT");
            var t=hub.transition(hub.current(body),"DRAFT");
            return runHub(s,null,t,(ObjectNode)body.get("arguments"),true);
        }
        boolean disable=op.equals("POST /api/hub/disable");
        var permissions=disable?null:erp.permissions(s.user,s.grant);
        ToolHub.Spec next;
        synchronized(catalog){
            if(op.equals("POST /api/hub/save")){
                require(!catalog.snapshot().tools().containsKey(body.path("name").asText()),409,"NAME_EXISTS");
                require(ApiLab.allowed(body.path("source").asText(),permissions),403,"ERP_ACTION_DENIED");
                var check=s.receipt;
                next=hub.save(body,check==null?"":check.valid(s.grant));
            }else{
                keys(body,"name","revision");
                require(disable||op.equals("POST /api/hub/publish"),404,"NOT_FOUND");
                var current=hub.current(body);
                if(!disable)require(ApiLab.allowed(current.source(),permissions),403,"ERP_ACTION_DENIED");
                next=hub.transition(current,disable?"OFF":"LIVE");
                if(disable)clients.values().removeIf(c->c.only().equals(next.name()));
            }
            catalog.update(policy->policy.event(s.user,next.status(),next.name(),next.audience()));
        }
        return next;
    }

    @Override Object route(String method,String path,ObjectNode b,String auth) throws Exception {
        String op = method + " " + path;
        if (op.equals("GET /health")) return of("service","bear-studio","erp",erp.base,"flows",flows!=null,"console","1".equals(System.getenv("BEAR_CONSOLE")));
        if (op.equals("POST /api/login")) {
            keys(b,"user","pin");
            String user = b.path("user").asText();
            require(PINS.containsKey(user) && PINS.get(user).equals(b.path("pin").textValue()),401,"LOGIN_FAILED");
            sessions.values().removeIf(v -> !v.valid());
            clients.values().removeIf(v -> !v.valid());
            String sessionId = token();
            sessions.put(sessionId,new Session(user));
            return of("session",sessionId,"user",user);
        }

        Client client = clients.get(auth);
        Session s = client != null ? client.session() : sessions.get(auth);
        require(s != null && s.valid() && (client==null || client.valid()),401,"LOGIN_REQUIRED");
        if (op.equals("GET /api/tools")) {
            List<Object> available = new ArrayList<>();
            try {
                var rights=erp.permissions(s.user,s.grant);
                String site=rights.site();
                if(hub!=null && client!=null && client.only().equals(ApiLab.BUILDER)){
                    require(s.admin(),403,"ADMIN_REQUIRED");
                    return of("tools",List.of(ApiLab.schema()),"site",site);
                }
                var state=catalog.snapshot();
                for (String name : state.tools().keySet()) {
                    Tool t=state.resolve(name,s.user);
                    if (permits(s,client,t,site)) {
                        available.add(t.schema(site));
                    }
                }
                if(hub!=null)for(var spec:hub.list()){
                    if((client==null||client.allows(spec.name())) && hub.visible(spec,s.user,site) && ApiLab.allowed(spec.source(),rights))available.add(spec.schema());
                }
                if(flows!=null) available.addAll(flows.schemas(new Runner(s,client,site)));
                return of("tools",available,"site",site);
            } catch (Failure e) {
                return of("tools",List.of(),"reason",e.code);
            }
        }
        if (method.equals("POST") && path.matches("/api/tools/[a-z][a-z0-9_]{0,47}")) {
            String name=path.substring("/api/tools/".length());
            if(hub!=null && name.equals(ApiLab.BUILDER)){
                require(client!=null && client.only().equals(ApiLab.BUILDER),403,"CLIENT_DENIED");
                return probeApi(s,client,b,true);
            }
            if(flows!=null && name.startsWith("flow_")){
                var runner=new Runner(s,client,null);
                return flows.submit(runner,runner.boundSite,name,b);
            }
            var spec=hub==null?null:hub.find(name);
            if(spec!=null)return runHub(s,client,spec,b,false);
            return execute(s,name,b,false,client);
        }
        require(client == null,403,"TOOL_ONLY");
        if(hub!=null && path.startsWith("/api/hub"))return manageHub(s,op,b);
        if(flows!=null && path.startsWith("/api/flows")){
            var runner=new Runner(s,null,null);
            String site=runner.boundSite;
            return switch(op){
                case "GET /api/flows" -> flows.view(runner,site);
                case "POST /api/flows" -> flows.create(runner,b);
                case "POST /api/flows/job" -> flows.command(runner,site,b);
                case "POST /api/flows/send" -> flows.send(runner,site,b);
                case "POST /api/flows/clock" -> flows.clock(runner,b);
                default -> throw new Failure(404,"NOT_FOUND");
            };
        }
        switch (op) {
            case "GET /api/library":
            case "POST /api/library":
            case "POST /api/download":
            case "POST /api/inspect":
                return library(s,op,b);
            case "GET /api/access": return access(s);
            case "POST /api/request": {
                keys(b,"tool","minutes","reason");
                String name=field(b,"tool","[a-z][a-z0-9_]{0,47}");
                String site=erp.scope(s.user,s.grant);
                catalog.update(policy->{
                    Tool t=catalog.snapshot().tools().get(name);
                    require(t!=null && t.live() && t.audience().equals("approval"),403,"NOT_REQUESTABLE");
                    return policy.apply(s.user,site,name,Access.text(b,"reason"),Access.minutes(b),System.currentTimeMillis());
                });
                return of("submitted",true);
            }
            case "POST /api/revoke-client": {
                keys(b,"id");
                String id=field(b,"id","[a-f0-9-]{36}");
                var target=clients.values().stream().filter(v->v.id().equals(id) &&
                        (s.admin() || v.session().user.equals(s.user))).findFirst()
                        .orElseThrow(()->new Failure(404,"CLIENT_NOT_FOUND"));
                clients.values().remove(target);
                catalog.update(p->p.event(s.user,"CLIENT_REVOKE",target.session().user,id));
                return of("revoked",true);
            }
            case "POST /api/bind":
                keys(b,"code");
                String grant = erp.exchange(s.user,field(b,"code","[a-f0-9-]{36}"));
                synchronized(s) {
                    unbind(s);
                    s.grant = grant;
                }
                catalog.update(p->p.event(s.user,"BIND","ERP","本人测试账号"));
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
                catalog.update(p->p.event(s.user,path.endsWith("logout")?"LOGOUT":"UNBIND","ERP","会话解除"));
                return of("bound",false);
            case "POST /api/client":
                synchronized(s) {
                    String site=erp.scope(s.user,s.grant);
                    return issue(s,site,b);
                }
            case "GET /api/me":
                return of("user",s.user,"bound",!s.grant.isEmpty(),"erp",erp.base);
        }
        require(s.admin(),403,"ADMIN_REQUIRED");
        if (method.equals("GET") && path.matches("/api/audit/[a-f0-9-]{36}")) {
            return audit.read(path.substring("/api/audit/".length()));
        }
        switch (op) {
            case "POST /api/role": {
                keys(b,"user","role");
                String user=field(b,"user","lin|mei");
                String role=field(b,"role","operator|warehouse");
                catalog.update(p->p.assign(user,role));
                clients.values().removeIf(v->v.session().user.equals(user));
                return of("role",role);
            }
            case "POST /api/decide": {
                keys(b,"id","action","minutes","note");
                String id=field(b,"id","[a-f0-9-]{36}");
                String action=field(b,"action","APPROVED|REJECTED|REVOKED");
                int minutes=action.equals("APPROVED")?Access.minutes(b):0;
                catalog.update(p->p.decide(id,action,minutes,Access.text(b,"note"),System.currentTimeMillis()));
                if(action.equals("REVOKED")) {
                    var granted=catalog.snapshot().policy().applications().stream().filter(a->a.id().equals(id)).findFirst().orElseThrow();
                    clients.values().removeIf(v->v.session().user.equals(granted.user()) && (v.allows(granted.tool()) || dependsOn(v,granted.tool())));
                }
                return of("decision",action);
            }
            case "GET /api/monitor": return monitor(s);
            case "GET /api/audit": return audit.read("");
            case "GET /api/catalog": {
                var snapshot=catalog.snapshot();
                var materials=new ArrayList<Object>();
                snapshot.book().latest().stream().filter(Library.Edition::enabled).forEach(e->
                        materials.add(of("id",e.id(),"kind",e.kind(),"tool",e.tool(),"pin",e.pin())));
                if(flows!=null) materials.addAll(flows.dependencies());
                return of("connection",snapshot.connection(),"tools",snapshot.tools(),"tracks",snapshot.tracks(),
                        "materials",materials);
            }
            case "POST /api/import":
                return Workshop.ingest(catalog,b);
            case "POST /api/assist":
                return Workshop.assist(b);
            case "POST /api/lifecycle":
                return Workshop.change(catalog,b,(tool,sample)->probe(s,tool,sample));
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
                    require(!current.source().equals("/inventory") || !erp.retired(),410,"SOURCE_RETIRED");
                    return catalog.change(current,current.with("LIVE"));
                }
                require(current.live(),409,"NOT_PUBLISHED");
                var disabled=catalog.change(current,current.with("OFF"));
                clients.values().removeIf(v->v.only().equals(current.name()) || dependsOn(v,current.name()));
                return disabled;
            default: throw new Failure(404,"NOT_FOUND");
        }
    }
}
