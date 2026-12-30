package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import static java.util.Map.of;
import static dev.bearmcp.release.LocalApi.*;

/** A probe can only target an exact registered GET; a URL is a lookup key, never an HTTP destination. */
final class ApiLab {
    static final String BUILDER="hub_create_draft";
    record Receipt(String stamp,String grant,long until){
        String valid(String current){
            return grant.equals(current)&&until>System.currentTimeMillis()?stamp:"";
        }
    }

    static Object schema(){
        return of("name",BUILDER,"description","调试已登记的 GET URL 并创建仅维护人可见的草稿，不发布。请填写准确的用途说明。",
                "inputSchema",of("type","object","additionalProperties",false,"required",List.of("url","name","description"),
                        "properties",of("url",of("type","string","description","完整的已登记 URL，不含查询串"),
                                "name",of("type","string","pattern","^hub_[a-z0-9_]{1,44}$"),
                                "description",of("type","string","minLength",2,"maxLength",160),
                                "arguments",of("type","object","additionalProperties",of("type","string")))));
    }

    static HubSources.Endpoint resolve(HubSources sources,JsonNode input){
        String url=field(input,"url","[^\\s]{1,256}");
        return sources.all().stream().filter(ep->!ep.web() && ep.url().equals(url)).findFirst()
                .orElseThrow(()->new Failure(400,"SOURCE_NOT_ALLOWED"));
    }

    static boolean allowed(String source, Source.Permissions permissions){
        var resource=Commerce.find(source);
        return resource==null || permissions.actions().contains(resource.action());
    }

    static Map<String,String> parameters(HubSources.Endpoint ep,JsonNode input){
        keys(input,ep.inputs().keySet().toArray(String[]::new));
        var args=new TreeMap<String,String>();
        for(var k:ep.inputs().keySet())args.put(k,field(input,k,HubSources.VALUE));
        return args;
    }

    static ObjectNode draft(HubSources.Endpoint ep,ObjectNode b){
        var inputs=new TreeMap<String,String>();
        var outputs=new TreeMap<String,String>();
        ep.inputs().keySet().forEach(k->inputs.put(k,k));
        var used=new HashSet<String>();
        for(String path:ep.paths()){
            String alias=path.substring(path.lastIndexOf('.')+1);
            if(!used.add(alias))alias="field"+(outputs.size()+1);
            outputs.put(path,alias);
        }
        var doc=JSON.createObjectNode().put("name",field(b,"name","hub_[a-z0-9_]{1,44}"))
                .put("description",field(b,"description","[^\\p{Cntrl}]{2,160}")).put("revision","")
                .put("source",ep.id()).put("audience","owner").putNull("recording");
        doc.set("inputs",JSON.valueToTree(inputs));
        doc.set("outputs",JSON.valueToTree(outputs));
        return doc;
    }

    static ObjectNode request(HubSources.Endpoint ep,String site,Map<String,String> args,boolean authenticated){
        boolean external=ep.id().startsWith("local_");
        var query=new LinkedHashMap<String,String>();
        query.put("site",site);
        query.putAll(args);
        var resource=Commerce.find(ep.id());
        String permission=external?"本机公开样例":resource==null?"inventory.read":resource.action();
        return JSON.valueToTree(of("method","GET","url",ep.url(),"query",query,"permission",permission,
                "authorization",!external&&authenticated?"Bearer ••••••••":"未携带"));
    }

    // Do not expose the upstream object or invent a success when an expected path is absent.
    static JsonNode safeResponse(HubSources.Endpoint ep,JsonNode raw){
        var result=JSON.createObjectNode();
        if(Commerce.find(ep.id())!=null)
            for(String key:List.of("code","message","requestId","timestamp","site"))result.set(key,raw.get(key));
        for(String path:ep.paths()){
            var parts=path.split("\\.");
            JsonNode value=raw;
            var target=result;
            for(int i=0;i<parts.length;i++){
                String part=parts[i];
                value=value.path(part);
                if(i==parts.length-1){
                    require((value.isNumber()||value.isBoolean()||value.isTextual()) && value.asText().length()<=512,502,"OUTPUT_MISMATCH");
                    target.set(part,value);
                }else target=target.withObjectProperty(part);
            }
        }
        return result;
    }
}
