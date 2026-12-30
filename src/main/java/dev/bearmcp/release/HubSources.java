package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;

/** Source definitions belong to the local operator, never to the model or uploaded file. */
final class HubSources {
    static final String KEY="[a-z][a-zA-Z0-9_]{0,39}";
    static final String VALUE="[A-Za-z0-9_-]{1,64}";
    record Endpoint(String id,String title,String kind,String url,String site,Map<String,String> inputs,
                    List<String> paths,ObjectNode recording) {
        String stamp() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(this)));
            } catch (Exception ex) { throw new IllegalStateException(ex); }
        }
        boolean web(){return kind.equals("WEB");}
        boolean matches(String actual){return site.equals("*") || site.equals(actual);}
    }
    final JsonNode sample;
    private final Source erp;
    private final Map<String,Endpoint> sources=new LinkedHashMap<>();
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    HubSources(Source erp) throws IOException {
        this.erp=erp;
        for(String id:List.of("products","inventory","inventory/v2")) {
            boolean product=id.equals("products");
            add(new Endpoint(id,product?"商品信息":"实时库存 "+(id.endsWith("v2")?"v2":"v1"),"GET",erp.base+"/"+id,
                    "*",Map.of("sku","B-100"),product?List.of("product.title","product.inStock","sku"):
                    List.of("sellable","asOf","warehouseSku","region"),null));
        }
        try(var input=Objects.requireNonNull(getClass().getResourceAsStream("/release/stock-recording.json"))) {
            sample=JSON.readTree(input);
            add(new Endpoint("stock_page","库存查询页 · B-100","WEB",erp.base+"/stock","SA",Map.of(),
                    List.of("field1"),normalize(sample)));
        }
        for(var resource:Commerce.ALL)add(resource.endpoint(erp.base));
        try(var input=Objects.requireNonNull(getClass().getResourceAsStream("/release/web-examples.json"))){
            for(var row:JSON.readTree(input)){
                var path=URI.create(row.path("startUrl").asText()).getPath();
                require(Set.of("/forum","/parcel","/repair").contains(path),400,"INVALID_EXAMPLE");
                add(new Endpoint(path.substring(1)+"_page",row.path("name").asText(),"WEB",erp.base+path,"SA",
                        Map.of(),List.of("field1","field2"),normalize(row)));
            }
        }
        var file=System.getenv("BEAR_HUB_SOURCES");
        if(file==null||file.isBlank())return;
        var entries=JSON.readTree(Path.of(file).toFile());
        require(entries.isArray() && entries.size()<=30,400,"INVALID_REGISTRY");
        for(var row:entries){
            String id=field(row,"id","local_[a-z0-9_]{1,32}"), title=field(row,"title","[^\\p{Cntrl}]{2,60}");
            String url=field(row,"url","http://127\\.0\\.0\\.1:[0-9]{4,5}/[a-zA-Z0-9_/-]{1,120}");
            int port=URI.create(url).getPort();
            require(port>1024 && port<65536,400,"INVALID_PORT");
            String site=field(row,"site",row.has("recording")?"SA":"SA|\\*");
            if(row.has("recording")){
                keys(row,"id","title","url","site","recording");
                var flow=normalize(row.get("recording"));
                require(url.equals(flow.path("startUrl").asText()),400,"SOURCE_NOT_ALLOWED");
                var paths=new ArrayList<String>();
                for(var s:flow.path("steps"))if(s.has("label"))paths.add("field"+(paths.size()+1));
                add(new Endpoint(id,title,"WEB",url,site,Map.of(),paths,flow));
            }else{
                keys(row,"id","title","url","site","inputs","paths");
                var inputs=new TreeMap<String,String>();
                require(row.path("inputs").isObject() && row.get("inputs").size()<=8,400,"INVALID_INPUT");
                for(var e:row.get("inputs").properties()){
                    require(e.getKey().matches(KEY) && !e.getKey().equalsIgnoreCase("site"),400,"INVALID_INPUT");
                    inputs.put(e.getKey(),field(row.get("inputs"),e.getKey(),VALUE));
                }
                var paths=new ArrayList<String>();
                require(row.path("paths").isArray() && row.get("paths").size()<=16,400,"INVALID_MAPPING");
                for(var p:row.get("paths")){
                    require(p.isTextual() && p.asText().matches(KEY+"(\\."+KEY+"){0,4}") && !paths.contains(p.asText()),400,"INVALID_MAPPING");
                    paths.add(p.asText());
                }
                require(!paths.isEmpty(),400,"INVALID_MAPPING");
                add(new Endpoint(id,title,"GET",url,site,inputs,paths,null));
            }
        }
    }
    private void add(Endpoint ep){require(sources.putIfAbsent(ep.id(),ep)==null,400,"DUPLICATE_SOURCE");}
    Collection<Endpoint> all(){return sources.values();}
    Endpoint get(String id){
        Endpoint ep=sources.get(id);
        require(ep!=null,409,"SOURCE_NOT_ALLOWED");
        return ep;
    }

    // The projection is for matching only. Do not retain snapshots, page text, input values or trace data.
    static ObjectNode normalize(JsonNode wf){
        require(wf.path("status").asText().equals("recorded") && !wf.has("format")
                && !wf.path("interrupted").asBoolean() && !wf.path("bundled").asBoolean()
                && wf.path("driver").asText("playwright").equals("playwright")
                && Set.of("read_only","requires_confirmation","").contains(wf.path("replaySafety").asText("")),
                400,"RECORDING_UNSUPPORTED");
        String start=field(wf,"startUrl","http://127\\.0\\.0\\.1:[0-9]{4,5}/[a-zA-Z0-9_/-]{1,120}");
        var steps=wf.path("steps");
        require(start.equals(wf.path("endUrl").asText()) && steps.isArray() && steps.size()>0 && steps.size()<=16,
                400,"RECORDING_UNSUPPORTED");
        var clean=JSON.createObjectNode().put("id",field(wf,"id","[0-9a-f-]{36}")).put("startUrl",start);
        var safe=clean.putArray("steps");
        int fields=0;
        for(var step:steps){
            require(!step.has("value") && !step.path("sensitive").asBoolean() && start.equals(step.path("url").asText()),
                    400,"RECORDING_UNSUPPORTED");
            var target=step.path("target");
            String kind=field(step,"kind","click|extract");
            var item=safe.addObject().put("kind",kind);
            if(kind.equals("click")){
                item.put("selector",field(target,"selector","#[A-Za-z][a-zA-Z0-9_-]{0,60}"));
            }else{
                require(target.path("selectorType").asText().equals("xpath"),400,"RECORDING_UNSUPPORTED");
                item.put("selector",field(target,"selector","[^\\p{Cntrl}]{1,300}"));
                item.put("label",field(target,"label","[^\\p{Cntrl}]{1,60}"));
                fields++;
            }
        }
        require(fields>0,400,"MISSING_OUTPUT");
        return clean;
    }

    JsonNode query(Endpoint ep,String grant,String site,Map<String,String> args){
        return query(ep,grant,site,args,ignored -> {});
    }

    JsonNode query(Endpoint ep,String grant,String site,Map<String,String> args,java.util.function.IntConsumer status){
        if(ep.web())return BrowserReplay.run(ep);
        var resource=Commerce.find(ep.id());
        if(resource!=null)return erp.document(resource,grant,site,args.get(resource.param()),status);
        if(ep.id().equals("products"))return erp.product(grant,site,args.get("sku"),status);
        if(!ep.id().startsWith("local_"))return erp.inventory(grant,site,args.get("sku"),"/"+ep.id(),status);
        // Exact operator-defined endpoint and query keys. Never forward an ERP grant.
        var url=new StringBuilder(ep.url()).append("?site=").append(site);
        args.forEach((k,v)->url.append('&').append(k).append('=').append(v));
        try {
            var request=HttpRequest.newBuilder(URI.create(url.toString())).timeout(Duration.ofSeconds(3)).GET().build();
            var result=http.send(request,HttpResponse.BodyHandlers.ofByteArray());
            status.accept(result.statusCode());
            require(result.statusCode()==200 && result.body().length<=262144,502,"UPSTREAM_FAILED");
            var row=JSON.readTree(result.body());
            require(row.isObject() && site.equals(row.path("site").asText()),502,"UPSTREAM_SCOPE");
            return row;
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new Failure(503,"UPSTREAM_FAILED");}
        catch(IOException e){throw new Failure(502,"UPSTREAM_FAILED");}
    }
}
