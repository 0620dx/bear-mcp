package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Map;
import java.util.function.IntConsumer;

import static dev.bearmcp.release.LocalApi.*;

/** A single approved connector for the local inventory release. */
final class Source {
    final String base = "http://127.0.0.1:" + port("BEAR_ERP_PORT", 18082);
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(800))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private JsonNode request(String path, String ticket, Map<String, String> post) {
        return request(path,ticket,post,ignored -> {});
    }

    private JsonNode request(String path, String ticket, Map<String, String> post, IntConsumer status) {
        try {
            var req = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofMillis(1200));
            if (!ticket.isBlank()) req.header("Authorization", "Bearer " + ticket);
            if (post != null) req.header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(post)));
            var response = client.send(req.build(), HttpResponse.BodyHandlers.ofByteArray());
            status.accept(response.statusCode());
            var data = JSON.readTree(response.body());
            if (response.statusCode() != 200) {
                throw switch (data.path("error").asText()) {
                    case "BIND_REQUIRED" -> new Failure(403,"BIND_REQUIRED");
                    case "ERP_ACTION_DENIED" -> new Failure(403,"ERP_ACTION_DENIED");
                    case "DOCUMENT_NOT_FOUND" -> new Failure(404,"DOCUMENT_NOT_FOUND");
                    case "INVALID_CODE" -> new Failure(400,"INVALID_CODE");
                    case "ERP_REVOKED" -> new Failure(403,"ERP_REVOKED");
                    case "ERP_SITE_DENIED" -> new Failure(403,"ERP_SITE_DENIED");
                    case "SOURCE_RETIRED" -> new Failure(410,"SOURCE_RETIRED");
                    case "SKU_NOT_FOUND" -> new Failure(404,"SKU_NOT_FOUND");
                    default -> new Failure(502,"ERP_ERROR");
                };
            }
            require(data.isObject(),502,"ERP_SCHEMA");
            return data;
        } catch (HttpTimeoutException e) {
            throw new Failure(504,"ERP_TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Failure(503,"ERP_UNAVAILABLE");
        } catch (IOException e) { throw new Failure(503,"ERP_UNAVAILABLE"); }
    }

    JsonNode product(String ticket,String site,String sku,IntConsumer status) {
        require(site.matches("SA|QA") && sku.matches("[A-Z0-9-]{1,32}"),400,"INVALID_INPUT");
        var row=request("/products?site="+site+"&sku="+sku,ticket,null,status);
        require(site.equals(row.path("site").asText()) && sku.equals(row.path("sku").asText()),502,"ERP_SCHEMA");
        return row;
    }

    boolean retired() { return request("/status","",null).path("retired").asBoolean(); }

    boolean check() {
        var data = request("/status", "", null);
        require("bear-erp".equals(data.path("service").asText()) &&
                "GET /inventory".equals(data.path("endpoint").asText()) &&
                "inventory.read".equals(data.path("action").asText()),502,"ERP_SCHEMA");
        return data.path("retired").asBoolean();
    }

    String exchange(String user, String code) {
        var grant = request("/exchange","",Map.of("code",code));
        String ticket = grant.path("ticket").asText();
        require(ticket.matches("[a-f0-9-]{36}"),502,"ERP_SCHEMA");
        if (!user.equals(grant.path("user").asText())) {
            unlink(ticket);
            throw new Failure(403,"ACCOUNT_MISMATCH");
        }
        return ticket;
    }

    String watch(String owner) {
        return field(request("/watch",owner,Map.of()),"ticket","[a-f0-9-]{36}");
    }

    void unlink(String ticket) {
        if (!ticket.isEmpty()) {
            try { request("/unlink",ticket,Map.of()); }
            catch (Failure offline) { /* Local reference has already been dropped. */ }
        }
    }

    record Permissions(String site,java.util.Set<String> actions){}
    String scope(String user,String ticket){return permissions(user,ticket).site();}
    Permissions permissions(String user, String ticket) {
        require(!ticket.isBlank(),403,"BIND_REQUIRED");
        var data = request("/permissions",ticket,null);
        require(user.equals(data.path("user").asText()) &&
                "inventory.read".equals(data.path("action").asText()),403,"ERP_DENIED");
        String site = data.path("site").asText();
        require(site.equals("SA") || site.equals("QA"),403,"ERP_DENIED");
        var actions=new java.util.HashSet<String>();
        data.path("actions").forEach(a->actions.add(a.asText()));
        return new Permissions(site,actions);
    }

    JsonNode document(Commerce.Resource r,String grant,String site,String ref,IntConsumer status){
        require(site.matches("SA|QA") && ref!=null && ref.matches("[A-Z0-9-]{1,32}"),400,"INVALID_INPUT");
        var row=request(r.path()+"?site="+site+"&"+r.param()+"="+ref,grant,null,status);
        require(row.path("code").asText().equals("000000") && row.path("site").asText().equals(site)
                && ref.equals(row.path("data").path(r.param()).asText()),502,"ERP_SCHEMA");
        return row;
    }

    JsonNode inventory(String ticket, String site, String sku, String source) {
        return inventory(ticket,site,sku,source,ignored -> {});
    }

    JsonNode inventory(String ticket, String site, String sku, String source,IntConsumer status) {
        require(Catalog.SOURCES.contains(source),400,"SOURCE_NOT_ALLOWED");
        require(site.matches("SA|QA") && sku.matches("[A-Z0-9-]{1,32}"),400,"INVALID_INPUT");
        var data = request(source+"?site=" + site + "&sku=" + sku,ticket,null,status);
        if (source.endsWith("/v2") && data instanceof com.fasterxml.jackson.databind.node.ObjectNode raw)
            raw.set("sellable",raw.remove("availableQty"));
        require(site.equals(data.path("region").asText()) && sku.equals(data.path("warehouseSku").asText())
                && data.path("sellable").isInt() && data.path("asOf").isTextual(),502,"ERP_SCHEMA");
        return data;
    }
}
