package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;
import static java.util.Map.of;

/** Immutable draft revisions. The registry never stores untrusted recordings or credentials. */
final class ToolHub {
    final HubSources sources;
    private final Path file;
    private final Map<String,Spec> tools=new TreeMap<>();

    record Spec(String name,String description,String audience,String source,Map<String,String> inputs,
                Map<String,String> outputs,String revision,String status,String stamp){
        Spec state(String next){
            return new Spec(name,description,audience,source,inputs,outputs,revision,next,stamp);
        }
        boolean allows(String user){
            return user.equals("owner") || audience.equals("both") || audience.equals(user);
        }
        boolean live(){return status.equals("LIVE");}
        Object schema(){
            var props=new TreeMap<String,Object>();
            inputs.values().forEach(key->props.put(key,of("type","string","pattern","^[A-Za-z0-9_-]{1,64}$")));
            return of("name",name,"description",description,"inputSchema",of("type","object",
                    "properties",props,"required",props.keySet(),"additionalProperties",false));
        }
    }

    ToolHub(Path dir,Source erp) throws IOException {
        sources=new HubSources(erp);
        file=dir.resolve("hub.json");
        if(Files.exists(file)){
            for(var t:JSON.readValue(file.toFile(),Spec[].class))tools.put(t.name(),t);
        }
    }
    synchronized Spec find(String name){return tools.get(name);}
    synchronized List<Spec> list(){return List.copyOf(tools.values());}

    private Spec write(Spec next) throws IOException {
        var copy=new TreeMap<>(tools);
        copy.put(next.name(),next);
        var tmp=file.resolveSibling("hub.tmp");
        Files.write(tmp,JSON.writeValueAsBytes(copy.values()));
        Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        tools.put(next.name(),next);
        return next;
    }
    private static Map<String,String> mapping(JsonNode data,Collection<String> allowed){
        require(data.isObject(),400,"INVALID_MAPPING");
        var result=new TreeMap<String,String>();
        for(var item:data.properties()){
            String name=field(data,item.getKey(),HubSources.KEY);
            require(allowed.contains(item.getKey()) && !result.containsValue(name)
                    && !Set.of("site","user","role","token","constructor","prototype").contains(name),400,"INVALID_MAPPING");
            result.put(item.getKey(),name);
        }
        return Collections.unmodifiableMap(result);
    }

    synchronized Spec save(ObjectNode b,String testedSource) throws IOException {
        keys(b,"name","description","audience","source","inputs","outputs","revision","recording");
        var name=field(b,"name","hub_[a-z0-9_]{1,44}");
        require(!ApiLab.BUILDER.equals(name),400,"RESERVED_HUB");
        var current=find(name);
        require(current==null?tools.size()<100:!current.live(),409,"DISABLE_FIRST");
        require(field(b,"revision","[a-f0-9-]{0,36}").equals(current==null?"":current.revision()),409,"STALE_TOOL");
        var ep=sources.get(b.path("source").asText());
        if(ep.web()){
            require(ep.recording().equals(HubSources.normalize(b.path("recording"))),400,"RECORDING_MISMATCH");
        } else require(b.path("recording").isNull(),400,"INVALID_FIELDS");
        var in=mapping(b.path("inputs"),ep.inputs().keySet());
        var out=mapping(b.path("outputs"),ep.paths());
        require(in.size()==ep.inputs().size() && !out.isEmpty(),400,"INVALID_MAPPING");
        String desc=field(b,"description","[^\\p{Cntrl}]{2,160}").trim();
        require(desc.length()>=2,400,"INVALID_DESCRIPTION");
        String audience=field(b,"audience","owner|lin|mei|both");
        require(!ep.site().equals("SA")||!audience.equals("mei"),400,"SITE_DENIED");
        require(ep.web()||ep.stamp().equals(testedSource),409,"PROBE_FIRST");
        return write(new Spec(name,desc,audience,ep.id(),in,out,token(),"DRAFT",ep.stamp()));
    }

    synchronized Spec current(ObjectNode body){
        var t=find(body.path("name").asText());
        require(t!=null && t.revision().equals(body.path("revision").asText()),409,"STALE_TOOL");
        return t;
    }
    synchronized Spec transition(Spec expected,String next) throws IOException {
        require(find(expected.name())==expected,409,"STALE_TOOL");
        switch(next){
            case "TESTED","DRAFT" -> require(!expected.live(),409,"DISABLE_FIRST");
            case "LIVE" -> {
                require(expected.status().equals("TESTED"),409,"PREVIEW_FIRST");
                endpoint(expected);
            }
            case "OFF" -> require(expected.live(),409,"NOT_PUBLISHED");
            default -> throw new IllegalArgumentException();
        }
        return write(expected.state(next));
    }

    HubSources.Endpoint endpoint(Spec t){
        var ep=sources.get(t.source());
        require(t.stamp().equals(ep.stamp()),409,"STALE_TOOL");
        if(ep.web()) require(BrowserReplay.configured(),503,"RUNNER_OFFLINE");
        return ep;
    }
    boolean visible(Spec t,String user,String site){
        if(t==null || !t.live() || !t.allows(user))return false;
        try{return endpoint(t).matches(site);}catch(Failure e){return false;}
    }

    ObjectNode invoke(Spec t,ObjectNode args,String site,String grant){
        var ep=endpoint(t);
        require(ep.matches(site),403,"SITE_DENIED");
        keys(args,t.inputs().values().toArray(String[]::new));
        var query=new TreeMap<String,String>();
        t.inputs().forEach((k,v)->query.put(k,field(args,v,HubSources.VALUE)));
        var raw=sources.query(ep,grant,site,query);
        var reply=JSON.createObjectNode().put("simulated",true);
        var data=reply.putObject("data");
        t.outputs().forEach((path,key)->{
            JsonNode v=raw;
            for(String part:path.split("\\."))v=v.path(part);
            require((v.isBoolean()||v.isNumber()||v.isTextual()) && v.asText().length()<=512,502,"OUTPUT_MISMATCH");
            data.set(key,v);
        });
        if(ep.web())reply.put("runId",raw.get("runId").asText()).put("workflowId",ep.recording().path("id").asText());
        return reply;
    }
}
