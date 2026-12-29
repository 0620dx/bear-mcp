package dev.bearmcp.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static dev.bearmcp.release.Catalog.*;
import static dev.bearmcp.release.LocalApi.*;
import static java.util.Map.of;

/** Published material is data, never executable code or an authorization grant. */
final class Library {
    private static final String SLUG="[a-z][a-z0-9]*(?:-[a-z0-9]+)*";
    private static final Pattern VAR=Pattern.compile("\\{\\{(site|sku|quantity|asOf)\\}\\}");

    record Edition(String id,int version,String kind,String title,String body,String english,String tool,
                   int pin,String start,String end,boolean enabled) {
        Edition revise(int number,boolean on) {
            return new Edition(id,number,kind,title,body,english,tool,pin,start,end,on);
        }
        String status(State state,String user) {
            if(!enabled) return "OFF";
            var today=LocalDate.now(ZoneOffset.UTC);
            if(today.isBefore(LocalDate.parse(start))) return "FUTURE";
            if(today.isAfter(LocalDate.parse(end))) return "EXPIRED";
            var line=state.tracks().get(tool);
            var current=state.tools().get(tool);
            if(current==null || !current.live()) return "OFFLINE";
            if(line.history().size()!=pin || line.pilot().equals(user)) return "DRIFT";
            return "LIVE";
        }
    }
    record Book(Map<String,List<Edition>> entries) {
        List<Edition> latest() {
            return entries.values().stream().map(v->v.get(v.size()-1))
                    .sorted(Comparator.comparing(Edition::kind).thenComparing(Edition::id)).toList();
        }
        Edition current(String id) {
            var list=entries.get(id);
            return list==null?null:list.get(list.size()-1);
        }
    }

    private static LocalDate date(ObjectNode input,String key) {
        try { return LocalDate.parse(field(input,key,"[0-9]{4}-[0-9]{2}-[0-9]{2}")); }
        catch(DateTimeParseException e) { throw new Failure(400,"INVALID_DATES"); }
    }

    private static String template(String text) {
        String rest=VAR.matcher(text).replaceAll("");
        require(!rest.contains("{{") && !rest.contains("}}") && !text.isBlank(),400,"INVALID_TEMPLATE");
        return text;
    }

    private static Edition parse(ObjectNode b) {
        keys(b,"id","version","action","kind","title","body","english","tool","pin","start","end");
        String id=field(b,"id",SLUG),kind=field(b,"kind","skill|prompt|metric|sop|dictionary");
        require(id.length()<=48 && b.get("pin").isInt() && b.get("pin").asInt()>0,400,"INVALID_ENTRY");
        var start=date(b,"start");
        var end=date(b,"end");
        require(!end.isBefore(start),400,"INVALID_DATES");
        String body=field(b,"body","(?s).{1,1600}").strip();
        String english=field(b,"english","(?s).{0,1600}").strip();
        require(!body.isEmpty(),400,"EMPTY_TEXT");
        if(kind.equals("prompt")) {
            template(body);
            template(english);
        } else require(english.isEmpty(),400,"INVALID_ENTRY");
        return new Edition(id,b.get("version").intValue()+1,kind,Access.text(b,"title"),body,english,
                field(b,"tool","[a-z][a-z0-9_]{0,47}"),b.get("pin").intValue(),start.toString(),end.toString(),true);
    }

    static Book edit(State state,ObjectNode b) {
        String id=field(b,"id",SLUG), action=field(b,"action","publish|withdraw|restore");
        var entries=new TreeMap<>(state.book().entries());
        var history=new ArrayList<>(entries.getOrDefault(id,List.of()));
        int size=history.size();
        require(b.path("version").isInt() && b.get("version").intValue()==size,409,"STALE_ENTRY");
        Edition next;
        if(action.equals("publish")) {
            next=parse(b);
            if(size>0) {
                var old=history.get(size-1);
                require(old.kind.equals(next.kind) && old.tool.equals(next.tool),409,"ENTRY_SCOPE");
            }
        } else {
            require(size>0,404,"ENTRY_UNAVAILABLE");
            if(action.equals("withdraw")) {
                keys(b,"id","action","version");
                require(history.get(size-1).enabled(),409,"STALE_ENTRY");
                next=history.get(size-1).revise(size+1,false);
            } else {
                keys(b,"id","action","version","target");
                int target=b.get("target").asInt();
                require(b.get("target").isInt() && target>=1 && target<size && history.get(target-1).enabled,
                        400,"INVALID_VERSION");
                next=history.get(target-1).revise(size+1,true);
            }
        }
        if(next.enabled()) {
            var t=state.tools().get(next.tool);
            require(t!=null && t.live() && state.tracks().get(next.tool).history().size()==next.pin,409,"STALE_TOOL");
            if(action.equals("restore")) require(next.status(state,"owner").equals("LIVE"),409,"ENTRY_EXPIRED");
        }
        history.add(next);
        entries.put(id,List.copyOf(history));
        return new Book(Map.copyOf(entries));
    }

    static Object list(State state,String user,String site,Predicate<Tool> allowed) {
        List<Object> result=new ArrayList<>();
        for(var entry:state.book().latest()) {
            String status=entry.status(state,user);
            if(user.equals("owner")) {
                result.add(of("item",entry,"status",status,"history",state.book().entries().get(entry.id)));
            } else if(status.equals("LIVE") && allowed.test(state.resolve(entry.tool,user))) {
                result.add(of("item",entry,"status",status));
            }
        }
        return of("entries",result,"site",site,"today",LocalDate.now(ZoneOffset.UTC).toString());
    }

    static Edition resolve(State state,ObjectNode b,String user,Predicate<Tool> allowed) {
        var item=state.book().current(field(b,"id",SLUG));
        require(item!=null && item.status(state,user).equals("LIVE")
                && allowed.test(state.resolve(item.tool,user)),404,"ENTRY_UNAVAILABLE");
        require(b.path("version").isInt() && b.get("version").intValue()==item.version,409,"STALE_ENTRY");
        return item;
    }

    static Object download(Edition item,Tool t) throws IOException {
        require(item.kind.equals("skill"),400,"INVALID_ENTRY");
        String markdown="---\nname: "+item.id+"\ndescription: "+JSON.writeValueAsString(item.title)+
                "\n---\n\n# "+item.title+"\n\nSkill v"+item.version+" · "+item.start+" 至 "+item.end+" (UTC)\n\n"+
                "依赖 MCP 工具 `"+t.name()+"` v"+item.pin+"，须由使用者单独授权。使用前在平台确认仍有效。"+
                "禁止代传身份；工具不可用、已撤权或版本不匹配时停止。\n\n"+
                "参数：`"+t.siteKey()+"`（本人站点）和 `"+t.skuKey()+"`（商品编码）。"+
                "返回：`"+t.fields().get("sellable")+"`（可售件数）、`"+t.fields().get("asOf")+"`（快照时间）。\n\n"+
                item.body+"\n\n覆盖天数 = 可售件数 × 7 ÷ 过去七天销量合计，保留两位小数。未提供销量时不计算。\n";
        return of("filename","SKILL.md","folder",item.id,"markdown",markdown);
    }

    interface Read { Reply call(ObjectNode args) throws IOException; }

    static Object run(Edition entry,Tool tool,String site,ObjectNode b,Read read) throws IOException {
        keys(b,"id","version","language","rows");
        String lang=field(b,"language","zh|en");
        boolean prompt=entry.kind.equals("prompt");
        require(prompt||entry.kind.equals("skill"),400,"READ_ONLY_DOCUMENT");
        var rows=b.get("rows");
        require(rows.isArray() && !rows.isEmpty() && rows.size()<=(prompt?1:6),400,"INVALID_ROWS");
        var seen=new HashSet<String>();
        for(var row:rows) {
            keys(row,"sku","sold7");
            var sold=row.path("sold7");
            require(seen.add(field(row,"sku","[A-Z0-9-]{1,32}")) &&
                    (sold.isNull() || (sold.isInt() && sold.intValue()>=0)),400,"INVALID_ROWS");
        }
        var results=JSON.createArrayNode();
        for(var row:rows) {
            String sku=row.get("sku").textValue();
            var args=JSON.createObjectNode().put(tool.siteKey(),site).put(tool.skuKey(),sku);
            var response=read.call(args);
            var value=JSON.valueToTree(response.value());
            var out=results.addObject().put("sku",sku).put("traceId",value.path("traceId").asText());
            if(!prompt) out.set("sold7",row.get("sold7"));
            if(response.status()!=200) {
                if(response.status()==403 || response.status()==401 || response.status()==409)
                    throw new Failure(response.status(),value.path("error").asText());
                out.put("status",value.path("error").asText());
                continue;
            }
            var data=value.path("data");
            int qty=data.path(tool.fields().get("sellable")).intValue();
            String asOf=data.path(tool.fields().get("asOf")).asText();
            out.put("quantity",qty).put("asOf",asOf);
            if(prompt) {
                var fields=of("site",site,"sku",sku,"quantity",Integer.toString(qty),"asOf",asOf);
                String text=VAR.matcher(lang.equals("zh")?entry.body:entry.english).replaceAll(m->fields.get(m.group(1)));
                out.put("text",text).put("status","OK");
            } else {
                var sold=row.get("sold7");
                if(sold.asInt()>0) out.put("days",BigDecimal.valueOf(qty*7L)
                        .divide(BigDecimal.valueOf(sold.intValue()),2,RoundingMode.HALF_UP));
                out.put("status",qty==0?"OUT":sold.isNull()?"NO_SALES_DATA":sold.intValue()==0?"NO_SALES":"IN_STOCK");
            }
        }
        return of("site",site,"tool",entry.tool,"pin",entry.pin,"results",results,"simulated",true);
    }
}
