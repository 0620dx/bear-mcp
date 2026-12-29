package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static dev.bearmcp.release.LocalApi.*;
import static java.util.Map.of;

/** Persisted, bounded read-only workflows. Only the final, separately confirmed step can notify. */
final class Flows {
    static boolean enabled() { return "1".equals(System.getenv("BEAR_FLOWS")); }
    static final String NAME="flow_[a-z0-9_]{1,38}";
    private static final String ID="[a-f0-9-]{36}";
    private static final String REQUEST="[a-zA-Z0-9_-]{4,72}";
    private static final ZoneId ZONE=ZoneId.of("Asia/Riyadh");
    private static final Set<String> ACTIVE=Set.of("QUEUED","RUNNING");
    private static final Set<String> RETRYABLE=Set.of("FAILED","PAUSED");
    private static final Set<String> SENDABLE=Set.of("READY","REJECTED");

    interface Actor {
        String user();
        String site();
        boolean allows(Plan plan);
        Reply read(Plan plan,String sku) throws IOException;
        Actor service();
        void close();
    }

    record Plan(String name,String title,String tool,int version,List<String> skus,int threshold,
                String mode,String failure,String channel) {
        Object schema() {
            return of("name",name,"description",title+"。只读异步巡检，同一 requestId 查询进度，不自动发消息。",
                    "inputSchema",of("type","object","additionalProperties",false,"required",List.of("requestId"),
                            "properties",of("requestId",of("type","string","pattern","^"+REQUEST+"$"))));
        }
    }

    private final Path file;
    private final Robot robot=new Robot();
    private final Map<String,Actor> timers=new HashMap<>();
    private final Map<String,Actor> active=new HashMap<>();
    private final ScheduledExecutorService pool=Executors.newScheduledThreadPool(3,r->{
        var worker=new Thread(r,"bear-flow");worker.setDaemon(true);return worker;
    });
    private ObjectNode db;
    private ObjectNode table(String name){ return (ObjectNode)db.get(name); }

    Flows(Path dir) throws IOException {
        file=dir.resolve("flows.json");
        if(Files.exists(file)) db=JSON.readValue(file.toFile(),ObjectNode.class);
        else {
            db=JSON.createObjectNode();
            for(String key:List.of("plans","jobs","clocks")) db.putObject(key);
        }
        for(var j:table("jobs")) {
            var job=(ObjectNode)j;
            if(ACTIVE.contains(job.path("status").asText())) fail(job,"PAUSED","RESTART");
            if(job.path("delivery").asText().equals("SENDING")) job.put("delivery","UNKNOWN");
        }
        for(var c:table("clocks")) ((ObjectNode)c).put("enabled",false);
        save();
        pool.scheduleWithFixedDelay(()->{
            try { tick(); } catch(Exception e) { System.err.println("Flow clock: "+e.getClass().getSimpleName()); }
        },250,400,TimeUnit.MILLISECONDS);
    }

    // Single writer. Reload the last durable snapshot rather than expose a failed write.
    private void save() throws IOException {
        var temp=file.resolveSibling("flows.tmp");
        try {
            Files.write(temp,JSON.writeValueAsBytes(db));
            Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } catch(IOException e) {
            if(Files.exists(file)) db=JSON.readValue(file.toFile(),ObjectNode.class);
            throw e;
        }
    }

    synchronized Plan plan(String name) {
        var raw=table("plans").get(name);
        return raw==null?null:JSON.convertValue(raw,Plan.class);
    }

    synchronized List<Object> dependencies() {
        List<Object> result=new ArrayList<>();
        for(var entry:table("plans").properties()) {
            var p=plan(entry.getKey());
            result.add(of("id",p.name,"kind","工作流","tool",p.tool,"pin",p.version));
        }
        return result;
    }

    synchronized List<Object> schemas(Actor actor) {
        return table("plans").properties().stream().map(e->plan(e.getKey())).filter(actor::allows)
                .map(Plan::schema).toList();
    }

    synchronized Object create(Actor a,ObjectNode b) throws IOException {
        require(a.user().equals("owner"),403,"ADMIN_REQUIRED");
        keys(b,"name","title","tool","version","skus","threshold","mode","failure","channel");
        String name=field(b,"name",NAME);
        require(!table("plans").has(name),409,"NAME_EXISTS");
        require(table("plans").size()<40,409,"FLOW_CAPACITY");
        var skus=new LinkedHashSet<String>();
        require(b.get("skus").isArray() && !b.get("skus").isEmpty() && b.get("skus").size()<=8,400,"INVALID_ROWS");
        for(var n:b.get("skus")) require(n.isTextual() && n.asText().matches("[A-Z0-9-]{1,32}") &&
                skus.add(n.asText()),400,"INVALID_ROWS");
        var limit=b.get("threshold");
        require(limit.isInt() && limit.intValue()>=0 && limit.intValue()<=100000 && b.get("version").isInt(),
                400,"INVALID_THRESHOLD");
        var p=new Plan(name,Access.text(b,"title"),field(b,"tool","[a-z][a-z0-9_]{0,47}"),
                b.get("version").intValue(),List.copyOf(skus),limit.intValue(),field(b,"mode","LOW|ALL|REPORT"),
                field(b,"failure","STOP|REVIEW"),field(b,"channel","feishu|wecom"));
        require(a.allows(p),409,"STALE_TOOL");
        table("plans").set(name,JSON.valueToTree(p));
        save();
        return p;
    }

    private boolean owns(Actor a,JsonNode j) {
        String user=j.path("user").asText();
        return user.equals(a.user()) || (a.user().equals("owner") && user.equals("watch"));
    }
    private boolean visible(Actor a,ObjectNode j,String site) {
        var p=plan(j.path("name").asText());
        return owns(a,j) && site.equals(j.path("site").asText()) && p!=null && a.allows(p);
    }

    synchronized Object view(Actor a,String site) {
        var plans=new ArrayList<Object>();
        boolean owner=a.user().equals("owner");
        for(var e:table("plans").properties()){
            var p=plan(e.getKey());
            if(!owner && !a.allows(p)) continue;
            var row=(ObjectNode)JSON.valueToTree(p);
            row.put("available",a.allows(p));
            if(owner && table("clocks").has(p.name)) row.set("clock",table("clocks").get(p.name).deepCopy());
            plans.add(row);
        }
        var jobs=new ArrayList<ObjectNode>();
        for(var n:table("jobs")) {
            var j=(ObjectNode)n;
            if(visible(a,j,site)) jobs.add(j.deepCopy());
        }
        Collections.reverse(jobs);
        return of("plans",plans,"jobs",jobs.stream().limit(60).toList(),"site",site,
                "zone",ZONE.getId(),"canSend",owner,"simulated",true);
    }

    synchronized ObjectNode submit(Actor a,String site,String name,ObjectNode input) throws IOException {
        keys(input,"requestId");
        var request=field(input,"requestId",REQUEST);
        var p=plan(name);
        require(p!=null && a.allows(p),403,"PLATFORM_DENIED");
        for(var n:table("jobs")){
            if(n.path("requestId").asText().equals(request) && n.path("user").asText().equals(a.user())
                    && n.path("site").asText().equals(site) && n.path("name").asText().equals(name))
                return ((ObjectNode)n).deepCopy();
        }
        require(table("jobs").size()<1000,409,"FLOW_CAPACITY");
        String id=token();
        var job=JSON.createObjectNode().put("id",id).put("requestId",request).put("user",a.user())
                .put("site",site).put("name",name).put("created",System.currentTimeMillis())
                .put("total",p.skus.size()).put("attempt",0).put("channel",p.channel)
                .put("group",site+" 库存值班群（模拟）");
        enqueue(job,a);
        return job.deepCopy();
    }

    private void enqueue(ObjectNode job,Actor a) throws IOException {
        require(active.size()<20,429,"BUSY");
        String id=job.get("id").asText();
        int attempt=job.path("attempt").asInt()+1;
        job.remove("error");
        job.put("attempt",attempt).put("status","QUEUED").put("step","CHECK")
                .put("delivery","NONE").put("sendCount",0).put("low",0).put("unknown",0);
        job.putArray("rows");
        table("jobs").set(id,job);
        save();
        active.put(id,a);
        scheduleStep(id,attempt);
    }

    private void scheduleStep(String id,int attempt) {
        pool.schedule(()->{
            try { step(id,attempt); }
            catch(Exception error){
                synchronized(this) {
                    var job=current(id,attempt);
                    if(job==null)return;
                    fail(job,"FAILED",error instanceof Failure f?f.code:"FLOW_ERROR");
                    active.remove(id);
                    try { save(); } catch(IOException io) { System.err.println("Cannot persist job status"); }
                }
            }
        },650,TimeUnit.MILLISECONDS);
    }
    private ObjectNode current(String id,int attempt) {
        var j=(ObjectNode)table("jobs").get(id);
        return j!=null && j.path("attempt").asInt()==attempt && ACTIVE.contains(j.path("status").asText())?j:null;
    }
    private static void fail(ObjectNode job,String status,String error) {
        job.put("status",status).put("error",error);
        if(Set.of("ERP_REVOKED","BIND_REQUIRED","PLATFORM_DENIED","STALE_TOOL","SITE_DENIED").contains(error))
            job.putArray("rows");
    }

    // No HTTP call is made under the workflow store lock.
    private void step(String id,int attempt) throws IOException {
        Actor a;
        Plan p;
        String sku,site;
        synchronized(this) {
            var j=current(id,attempt);
            if(j==null)return;
            a=active.get(id);
            p=plan(j.path("name").asText());
            site=j.path("site").asText();
            sku=p.skus.get(j.path("rows").size());
            j.put("status","RUNNING").put("step","READ "+sku);
            save();
        }
        require(a!=null && a.site().equals(site) && a.allows(p),403,"PLATFORM_DENIED");
        Reply reply=a.read(p,sku);
        var value=JSON.valueToTree(reply.value());
        require(a.site().equals(site) && a.allows(p),403,"PLATFORM_DENIED");
        synchronized(this) {
            var j=current(id,attempt);
            if(j==null)return;
            var rows=j.withArray("rows");
            var row=rows.addObject().put("sku",sku).put("traceId",value.path("traceId").asText());
            if(reply.status()!=200){
                String error=value.path("error").asText("FLOW_ERROR");
                row.put("error",error);
                if(p.failure.equals("STOP") || !Set.of("SKU_NOT_FOUND","ERP_TIMEOUT","ERP_UNAVAILABLE").contains(error)){
                    fail(j,"FAILED",error);
                    active.remove(id);save();return;
                }
                j.put("unknown",j.path("unknown").asInt()+1);
            } else {
                int qty=value.path("quantity").asInt(-1);
                require(qty>=0,502,"ERP_SCHEMA");
                row.put("quantity",qty).put("low",qty<=p.threshold).put("asOf",value.path("asOf").asText());
                if(qty<=p.threshold) j.put("low",j.path("low").asInt()+1);
            }
            if(rows.size()<p.skus.size()) {
                j.put("step","NEXT");save();scheduleStep(id,attempt);return;
            }
            int low=j.get("low").asInt(), unknown=j.get("unknown").asInt();
            boolean notify=p.mode.equals("ALL") || (p.mode.equals("LOW") && (low>0 || unknown>0));
            j.put("status","DONE").put("step","SUMMARY").put("delivery",notify?"READY":"SKIPPED")
                    .put("finished",System.currentTimeMillis());
            if(notify) j.put("message","【库存巡检】"+site+" 站，共 "+rows.size()+" 项；低库存 "+low+
                    " 项，待核实 "+unknown+" 项。请登录工作台查看。");
            active.remove(id);
            save();
        }
    }

    synchronized Object command(Actor a,String site,ObjectNode b) throws IOException {
        keys(b,"id","action");
        var id=field(b,"id",ID);
        var j=(ObjectNode)table("jobs").get(id);
        require(j!=null && visible(a,j,site),404,"JOB_UNAVAILABLE");
        if(field(b,"action","cancel|retry").equals("cancel")){
            require(ACTIVE.contains(j.path("status").asText()),409,"JOB_CHANGED");
            j.put("status","CANCELLED");
            active.remove(id);save();
        } else {
            require(RETRYABLE.contains(j.path("status").asText()),409,"JOB_CHANGED");
            Actor actor=j.get("user").asText().equals("watch")?timers.get(j.get("name").asText()):a;
            require(actor!=null,409,"APPROVE_CLOCK");
            enqueue(j,actor);
        }
        return j.deepCopy();
    }

    Object send(Actor a,String site,ObjectNode b) throws IOException {
        require(a.user().equals("owner"),403,"SEND_DENIED");
        keys(b,"id","confirm","simulateFailure");
        require(b.path("confirm").isBoolean() && b.path("confirm").asBoolean()
                && b.path("simulateFailure").isBoolean(),400,"CONFIRM_REQUIRED");
        String id=field(b,"id",ID),channel,message;
        Actor service=null;
        Plan p;
        synchronized(this) {
            var j=(ObjectNode)table("jobs").get(id);
            require(j!=null && visible(a,j,site),404,"JOB_UNAVAILABLE");
            String name=j.path("name").asText();
            p=plan(name);
            if(j.path("user").asText().equals("watch")) {
                service=timers.get(name);
                require(service!=null,409,"APPROVE_CLOCK");
            }
        }
        require(a.site().equals(site) && (service==null || (service.site().equals(site)&&service.allows(p))),
                403,"PLATFORM_DENIED");
        synchronized(this) {
            var j=(ObjectNode)table("jobs").get(id);
            require(visible(a,j,site) && (service==null || timers.get(p.name)==service),403,"PLATFORM_DENIED");
            require(j.path("status").asText().equals("DONE") && SENDABLE.contains(j.path("delivery").asText()),
                    409,"JOB_CHANGED");
            channel=j.path("channel").asText(); message=j.path("message").asText();
            j.put("delivery","SENDING").put("sender",a.user()).put("sendCount",j.path("sendCount").asInt()+1);
            save();
        }
        String outcome=robot.send(channel,id,message,b.path("simulateFailure").asBoolean());
        synchronized(this) {
            var j=(ObjectNode)table("jobs").get(id);
            j.put("delivery",outcome).put("sentAt",System.currentTimeMillis());save();
            return of("delivery",outcome);
        }
    }

    private static long nextDaily(String time) {
        var now=ZonedDateTime.now(ZONE);
        var next=now.with(LocalTime.parse(time));
        if(!next.isAfter(now)) next=next.plusDays(1);
        return next.toInstant().toEpochMilli();
    }

    Object clock(Actor owner,ObjectNode input) throws IOException {
        require(owner.user().equals("owner"),403,"ADMIN_REQUIRED");
        keys(input,"name","when");
        String name=field(input,"name",NAME);
        String when=field(input,"when","off|once|(?:[01][0-9]|2[0-3]):[0-5][0-9]");
        var p=plan(name);
        require(p!=null,404,"NOT_FOUND");
        Actor service=null;
        if(!when.equals("off")) {
            require(owner.allows(p),403,"PLATFORM_DENIED");
            service=owner.service();
            if(!service.allows(p)) {
                service.close();throw new Failure(403,"SERVICE_DENIED");
            }
        }
        Actor before;
        long next=when.equals("off")?0:when.equals("once")?System.currentTimeMillis()+5000:nextDaily(when);
        synchronized(this) {
            var clock=table("clocks").putObject(name);
            clock.put("when",when).put("enabled",service!=null).put("next",next).put("identity","watch")
                    .put("approvedBy",owner.user()).put("updated",System.currentTimeMillis());
            save();
            before=service==null?timers.remove(name):timers.put(name,service);
        }
        if(before!=null)before.close();
        return of("next",next);
    }

    private void tick() throws IOException {
        List<String> keys;
        synchronized(this) { keys=List.copyOf(timers.keySet()); }
        for(String name:keys) {
            Actor actor;
            long due;
            String when;
            synchronized(this) {
                var c=table("clocks").path(name);
                due=c.path("next").asLong();
                if(!c.path("enabled").asBoolean() || due>System.currentTimeMillis())continue;
                actor=timers.get(name);
                when=c.path("when").asText();
            }
            try {
                String site=actor.site();
                synchronized(this) {
                    if(actor!=timers.get(name))continue;
                    String slot=when.equals("once")?String.valueOf(due):
                            Instant.ofEpochMilli(due).atZone(ZONE).toLocalDate().toString();
                    var job=submit(actor,site,name,JSON.createObjectNode().put("requestId","timer-"+slot));
                    var c=(ObjectNode)table("clocks").get(name);
                    c.put("last",job.get("id").asText()).put("enabled",!when.equals("once"))
                            .put("next",when.equals("once")?0:nextDaily(when));save();
                }
            } catch(Failure error) {
                synchronized(this) {
                    if(actor!=timers.get(name))continue;
                    ((ObjectNode)table("clocks").get(name)).put("enabled",false).put("error",error.code);
                    save();
                }
            }
        }
    }
}
