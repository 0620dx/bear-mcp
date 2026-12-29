package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;
import static dev.bearmcp.release.Catalog.*;
import static java.util.Map.of;

/** Descriptions never control transport, credentials, audience or publication. */
final class Workshop {
    private static final String NAME="[a-z][a-z0-9_]{0,47}";
    private static Tool suggestion(JsonNode idea) {
        keys(idea,"source","name","description","quantity");
        var draft=JSON.createObjectNode().put("source",field(idea,"source","/inventory(/v2)?"))
                .put("name",field(idea,"name",NAME)).put("description",field(idea,"description","[^\\p{Cntrl}]{2,160}"))
                .put("siteKey","site").put("skuKey","sku").put("audience","approval");
        draft.putObject("fields").put("sellable",field(idea,"quantity",NAME)).put("asOf","as_of");
        return Tool.parse(draft);
    }

    static Object ingest(Catalog catalog,ObjectNode b) throws IOException {
        keys(b,"document","selected");
        var doc=b.path("document");
        var paths=doc.path("paths");
        require(doc.path("openapi").asText().matches("3\\.[01]\\.\\d+") && paths.isObject()
                && paths.size()<=200 && b.path("selected").isArray(),400,"INVALID_DOCUMENT");
        var selected=new HashSet<String>();
        for(var n:b.path("selected"))
            require(n.isTextual() && SOURCES.contains(n.asText()) && selected.add(n.asText()),400,"SOURCE_NOT_ALLOWED");
        var drafts=new ArrayList<Tool>();
        int skipped=0;
        for(var e:paths.properties()) {
            String path=e.getKey();
            var item=e.getValue();
            if (!item.isObject()) {skipped++;continue;}
            for(var verb:List.of("post","patch","delete","put","head","options","trace"))
                if(item.has(verb)) skipped++;
            if(!item.has("get")) continue;
            var op=item.path("get");
            if(!SOURCES.contains(path) || !op.isObject() || op.has("$ref") || item.has("$ref") || op.has("requestBody")) {
                skipped++;continue;
            }
            String id=op.path("operationId").asText(path.endsWith("v2")?"inventory_v2":"inventory_v1");
            var idea=JSON.createObjectNode().put("source",path).put("name",id)
                    .put("description",op.path("summary").asText("按站点和 SKU 查询库存")).put("quantity","available");
            try {
                var t=suggestion(idea);
                if(selected.isEmpty() || selected.contains(path)) drafts.add(t);
            } catch(Failure invalid) {skipped++;}
        }
        if(!selected.isEmpty()) {
            require(drafts.size()==selected.size(),400,"INVALID_SELECTION");
            catalog.insert(drafts);
        }
        return of("drafts",drafts,"skipped",skipped,"saved",!selected.isEmpty());
    }

    static Object assist(ObjectNode b) {
        keys(b,"goal","mode");
        String goal=Access.text(b,"goal");
        String mode=field(b,"mode","rules|model");
        if(mode.equals("rules")) {
            boolean v2=goal.contains("新版") || goal.toLowerCase(Locale.ROOT).contains("v2");
            var proposal=JSON.createObjectNode().put("source",v2?"/inventory/v2":"/inventory")
                    .put("name",v2?"stock_check_v2":"stock_check").put("description",goal)
                    .put("quantity",goal.contains("件数")?"units":"available");
            return of("mode",mode,"draft",suggestion(proposal));
        }
        String model=System.getenv("BEAR_LOCAL_MODEL");
        require(model!=null && !model.isBlank(),409,"MODEL_NOT_CONFIGURED");
        int port=port("BEAR_MODEL_PORT",11434);
        var prompt="You suggest a read-only stock tool. Respond only with JSON keys source (/inventory or /inventory/v2), "
                +"name (snake_case), description (Chinese, 2-160 chars), quantity (snake_case output alias). No other keys.";
        var body=of("model",model,"stream",false,"messages",List.of(of("role","system","content",prompt),
                of("role","user","content",goal)));
        try {
            var req=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/v1/chat/completions"))
                    .timeout(Duration.ofSeconds(20)).header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build();
            var result=HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
                    .send(req,HttpResponse.BodyHandlers.ofByteArray());
            require(result.statusCode()==200 && result.body().length<=65536,502,"MODEL_UNAVAILABLE");
            String answer=JSON.readTree(result.body()).path("choices").path(0).path("message").path("content").asText();
            return of("mode",mode,"draft",suggestion(JSON.readTree(answer)));
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(503,"MODEL_UNAVAILABLE");
        } catch(IOException|Failure e) {
            throw new Failure(502,"INVALID_MODEL_RESPONSE");
        }
    }

    interface Probe { Object test(Tool tool, Sample sample) throws IOException; }

    static Object change(Catalog catalog,ObjectNode b,Probe probe) throws IOException {
        String name=field(b,"name",NAME), op=field(b,"action","[a-z]+");
        var state=catalog.snapshot();
        var line=state.tracks().get(name);
        var current=state.tools().get(name);
        require(current!=null,404,"NOT_FOUND");
        require(line.revision().equals(b.path("revision").asText()),409,"STALE_TOOL");
        var candidate=line.candidate();
        Track next;
        Tool live=null;
        Object result=of();
        switch(op) {
            case "copy" -> {
                keys(b,"name","action","revision","target");
                var copy=new Tool(field(b,"target",NAME),current.description(),current.siteKey(),current.skuKey(),
                        "approval",current.fields(),"DRAFT",current.source());
                catalog.insert(List.of(copy));
                return of("draft",copy);
            }
            case "sample" -> {
                keys(b,"name","action","revision","sku","expected");
                require(line.pilot().isEmpty(),409,"STOP_PILOT");
                var n=b.path("expected");
                require(n.isInt() && n.intValue()>=0,400,"INVALID_SAMPLE");
                var sample=new Sample(field(b,"sku","B-100|B-200"),n.intValue());
                next=new Track(line.history(),candidate==null?null:candidate.with("DRAFT"),"",sample,line.uses(),token());
            }
            case "link","unlink" -> {
                keys(b,"name","action","revision","kind","consumer","owner","field");
                var use=new Dependency(field(b,"kind","Skill|Workflow|Report|Client|Tool"),
                        Access.text(b,"consumer"),Access.text(b,"owner"),field(b,"field",NAME+"|[*]"));
                var uses=new ArrayList<>(line.uses());
                if(op.equals("link")) {
                    require(use.field().equals("*") || current.fields().containsValue(use.field()),400,"UNKNOWN_OUTPUT");
                    require(!uses.contains(use) && uses.size()<100,409,"DUPLICATE_USE");
                    uses.add(use);
                } else require(uses.remove(use),404,"NOT_FOUND");
                next=new Track(line.history(),candidate,line.pilot(),line.sample(),List.copyOf(uses),token());
            }
            case "stage" -> {
                keys(b,"name","action","revision","tool");
                require(current.live() && line.pilot().isEmpty(),409,"STOP_PILOT");
                var draft=Tool.parse(b.path("tool"));
                require(name.equals(draft.name()) && current.audience().equals(draft.audience()),409,"SCOPE_CHANGED");
                require(!draft.with("LIVE").equals(current),409,"NO_CHANGE");
                next=line.stage(draft,"");
            }
            case "test" -> {
                keys(b,"name","action","revision");
                require(candidate!=null && line.pilot().isEmpty(),409,"STAGE_FIRST");
                result=probe.test(candidate,line.sample());
                next=line.stage(candidate.with("TESTED"),"");
            }
            case "pilot","release" -> {
                if(op.equals("pilot")) keys(b,"name","action","revision","user");
                else keys(b,"name","action","revision");
                require(current.live() && candidate!=null && candidate.status().equals("TESTED"),409,"PREVIEW_FIRST");
                result=probe.test(candidate,line.sample());
                if(op.equals("pilot")) {
                    String user=field(b,"user","lin|mei");
                    // Only preselect eligible accounts; the ERP remains authoritative at run time.
                    var policy=state.policy();
                    boolean eligible=current.audience().equals("approval")
                            ? policy.applications().stream().anyMatch(a->a.user().equals(user) && a.tool().equals(name)
                                    && a.effective(System.currentTimeMillis()).equals("APPROVED"))
                            : policy.permittedUntil(current,user,"",System.currentTimeMillis())>0;
                    require(eligible,403,"PLATFORM_DENIED");
                    next=line.stage(candidate,user);
                } else {
                    live=candidate.with("LIVE");
                    next=line.advance(live);
                }
            }
            case "stop","discard" -> {
                keys(b,"name","action","revision");
                require(candidate!=null,409,"STAGE_FIRST");
                if(!line.pilot().isBlank()) result=probe.test(current,line.sample());
                next=line.stage(op.equals("stop")?candidate:null,"");
            }
            case "rollback" -> {
                keys(b,"name","action","revision","version");
                var v=b.path("version");
                require(current.live() && candidate==null && v.isInt() && v.intValue()>0 &&
                        v.intValue()<line.history().size(),409,"INVALID_VERSION");
                var old=line.history().get(v.intValue()-1);
                // Never restore a previous policy, even when an older release was public.
                live=new Tool(name,old.description(),old.siteKey(),old.skuKey(),current.audience(),
                        old.fields(),"LIVE",old.source());
                result=probe.test(live,line.sample());
                next=line.advance(live);
            }
            default -> throw new Failure(400,"INVALID_ACTION");
        }
        catalog.transition(name,line,next,live,op.toUpperCase(Locale.ROOT));
        return of("track",next,"probe",result);
    }
}
