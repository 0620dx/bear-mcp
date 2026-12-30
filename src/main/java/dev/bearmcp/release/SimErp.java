package dev.bearmcp.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static java.util.Map.of;

/** Independent test ERP. Console controls only modify this process's synthetic fixtures. */
public final class SimErp extends LocalApi {
    private static final Map<String, String> ERP_PIN = of("owner", "6100", "lin", "6101", "mei", "6102");
    private record Identity(String user, Instant until) {}
    private final Map<String, Identity> codes = new ConcurrentHashMap<>();
    private final Map<String, Identity> grants = new ConcurrentHashMap<>();
    private volatile Set<String> revoked = Set.of();
    private final Map<String,Set<String>> blocked=new ConcurrentHashMap<>();
    private volatile int quantity = 24;
    private volatile boolean slow, retired;

    public static void main(String[] args) throws Exception {
        new SimErp().listen(port("BEAR_ERP_PORT", 18082), "erp");
    }

    private String site(String user) { return user.equals("mei") ? "QA" : "SA"; }

    @Override Object route(String method, String path, ObjectNode b, String auth) throws Exception {
        if(method.equals("GET") && path.startsWith("/v1/")){
            var r=Commerce.find(path.substring(4));
            require(r!=null,404,"NOT_FOUND");
            var identity=grants.get(auth);
            require(identity!=null && identity.until.isAfter(Instant.now()),401,"BIND_REQUIRED");
            var user=identity.user;
            require(!revoked.contains(user),403,"ERP_REVOKED");
            require(site(user).equals(b.path("site").asText()),403,"ERP_SITE_DENIED");
            keys(b,"site",r.param());
            if(slow)Thread.sleep(2200);
            require(grants.containsKey(auth)&&identity.until.isAfter(Instant.now())&&!revoked.contains(user),403,"ERP_REVOKED");
            require(Commerce.actions(user,blocked.getOrDefault(user,Set.of())).contains(r.action()),403,"ERP_ACTION_DENIED");
            return Commerce.read(r,b,site(user),user.equals("mei")?12:quantity);
        }
        switch (method + " " + path) {
            // Public synthetic supplier page, like /status. No credential or private data.
            case "GET /forum":
            case "GET /parcel":
            case "GET /repair":
                try(var html=Objects.requireNonNull(getClass().getResourceAsStream("/release"+path+".html"))){
                    return new Html(new String(html.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
                }
            case "GET /stock":
                return new Html("<!doctype html><meta charset=utf-8><title>SA 库存核对</title>"
                        +"<h1>SA / B-100</h1><details><summary id=query>查询可售库存</summary>"
                        +"<p>可售件数：<span id=stock>"+quantity+"</span></p></details>");
            case "GET /access-demo":
                var rows=new ArrayList<Object>();
                for(String u:List.of("owner","lin","mei"))
                    rows.add(of("user",u,"base",Commerce.actions(u,Set.of()),"blocked",blocked.getOrDefault(u,Set.of())));
                return of("people",rows,"resources",Commerce.ALL);
            case "POST /access-demo":
                keys(b,"user","blocked");
                String account=field(b,"user","owner|lin|mei");
                var denied=new HashSet<String>();
                require(b.path("blocked").isArray(),400,"INVALID_FIELDS");
                for(var action:b.path("blocked")){
                    require(Commerce.actions(account,Set.of()).contains(action.asText()),400,"INVALID_ACTION");
                    denied.add(action.asText());
                }
                blocked.put(account,Set.copyOf(denied));
                return of("saved",true);
            case "GET /status":
                return of("service","bear-erp","quantity",quantity,"slow",slow,"retired",retired,"revoked",revoked,
                        "endpoint","GET /inventory","action","inventory.read");
            case "POST /fixture":
                if (b.has("retired")) {
                    keys(b,"quantity","slow","revoked","retired");
                    require(b.get("retired").isBoolean(),400,"INVALID_FIXTURE");
                } else keys(b, "quantity", "slow", "revoked");
                require(b.path("quantity").isInt() && b.get("quantity").intValue() >= 0 &&
                        b.get("slow").isBoolean() && b.get("revoked").isArray(),400,"INVALID_FIXTURE");
                var next = new HashSet<String>();
                for (var u : b.get("revoked")) {
                    require(ERP_PIN.containsKey(u.asText()) || u.asText().equals("watch"),400,"UNKNOWN_ACCOUNT");
                    next.add(u.asText());
                }
                revoked = Set.copyOf(next);
                quantity = b.get("quantity").intValue();
                slow = b.get("slow").booleanValue();
                if (b.has("retired")) retired=b.get("retired").booleanValue();
                return of("saved",true);
            case "POST /code":
                keys(b, "user", "pin");
                String user = b.path("user").asText();
                require(ERP_PIN.containsKey(user) && ERP_PIN.get(user).equals(b.path("pin").textValue()),401,"ERP_LOGIN_FAILED");
                String code = token();
                codes.entrySet().removeIf(e -> e.getValue().until().isBefore(Instant.now()));
                codes.put(code, new Identity(user, Instant.now().plusSeconds(120)));
                return of("code",code,"expiresIn",120);
            case "POST /exchange":
                keys(b, "code");
                var proof = codes.remove(b.path("code").asText());
                require(proof != null && proof.until().isAfter(Instant.now()),400,"INVALID_CODE");
                String ticket = token();
                grants.entrySet().removeIf(e -> e.getValue().until().isBefore(Instant.now()));
                grants.put(ticket, new Identity(proof.user(), Instant.now().plusSeconds(3600)));
                return of("user",proof.user(),"ticket",ticket);
            case "POST /watch":
                keys(b);
                var admin=grants.get(auth);
                require(admin!=null && admin.user.equals("owner") && admin.until.isAfter(Instant.now())
                        && !revoked.contains("owner") && !revoked.contains("watch"),403,"ERP_REVOKED");
                String service=token();
                grants.put(service,new Identity("watch",Instant.now().plusSeconds(7*86400)));
                return of("ticket",service);
            case "POST /unlink":
                grants.remove(auth);
                return of("removed",true);
            case "GET /permissions":
            case "GET /inventory":
            case "GET /products":
            case "GET /inventory/v2":
                var identity = grants.get(auth);
                require(identity != null && identity.until().isAfter(Instant.now()),401,"BIND_REQUIRED");
                String id = identity.user();
                require(!revoked.contains(id),403,"ERP_REVOKED");
                if (path.equals("/permissions")) return of("user",id,"site",site(id),"action","inventory.read",
                        "actions",Commerce.actions(id,blocked.getOrDefault(id,Set.of())));
                keys(b,"site","sku");
                require(site(id).equals(b.path("site").asText()),403,"ERP_SITE_DENIED");
                if (slow) Thread.sleep(2200);
                require(grants.containsKey(auth) && !revoked.contains(id),403,"ERP_REVOKED");
                require(!retired || !path.equals("/inventory"),410,"SOURCE_RETIRED");
                String sku = b.get("sku").asText();
                int stock = switch (sku) {
                    case "B-100" -> site(id).equals("SA") ? quantity : 12;
                    case "B-200" -> 0;
                    default -> throw new Failure(404,"SKU_NOT_FOUND");
                };
                if (path.equals("/products")) return of("site",site(id),"sku",sku,
                        "product",of("title",sku.equals("B-100")?"棉质短袖":"帆布手袋","inStock",stock>0));
                return of("warehouseSku",sku,"region",site(id),path.endsWith("/v2")?"availableQty":"sellable",stock,
                        "asOf",Instant.now().toString(),"internalCost",17,"supplier","fixture-private");
            default: throw new Failure(404,"NOT_FOUND");
        }
    }
}
