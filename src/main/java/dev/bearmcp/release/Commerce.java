package dev.bearmcp.release;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;
import static java.util.Map.of;

/** Read-only, synthetic ERP documents. Each resource has its own independently revocable action. */
final class Commerce {
    record Resource(String id,String title,String param,String example,List<String> fields){
        String path(){return "/v1/"+id;}
        String action(){return id+".read";}
        HubSources.Endpoint endpoint(String base){
            return new HubSources.Endpoint(id,title,"GET",base+path(),"*",of(param,example),
                    fields.stream().map(k->"data."+k).toList(),null);
        }
    }

    static final List<Resource> ALL=List.of(
        new Resource("orders","订单详情","orderNo","SO-1001",List.of("orderNo","state","amount.total","amount.currency","items","buyer")),
        new Resource("shipments","包裹物流","trackingNo","TR-1001",List.of("trackingNo","carrier","state","lastEvent.city","lastEvent.at")),
        new Resource("returns","售后退货","returnNo","RT-1001",List.of("returnNo","orderNo","reason","stage","refund")),
        new Resource("payments","收款对账","paymentNo","PAY-1001",List.of("paymentNo","orderNo","method","paid","settled","currency")),
        new Resource("purchase","采购到货","poNo","PO-1001",List.of("poNo","sku","ordered","received","pending","warehouse")),
        new Resource("prices","站点售价","sku","B-100",List.of("sku","listPrice","salePrice","currency","promotion")),
        new Resource("batches","仓库批次","batchNo","LOT-1001",List.of("batchNo","sku","warehouse","reserved","available","inspectBy"))
    );
    static Resource find(String id){
        return ALL.stream().filter(r->r.id.equals(id)).findFirst().orElse(null);
    }
    static List<String> actions(String user,Set<String> denied){
        return ALL.stream().filter(r->!denied.contains(r.action()))
                .filter(r->switch(user){
                    case "owner" -> true;
                    case "lin" -> !Set.of("payments","purchase").contains(r.id);
                    case "mei" -> Set.of("orders","shipments","prices").contains(r.id);
                    default -> false;
                }).map(Resource::action).toList();
    }
    static Object read(Resource r,ObjectNode b,String site,int quantity){
        String ref=b.path(r.param).asText();
        String now=Instant.now().toString();
        var currency=site.equals("QA")?"QAR":"SAR";
        var warehouse=site.equals("SA")?"RUH-01":"DOH-01";
        boolean second=ref.equals(r.example.replace("1001","1002").replace("B-100","B-200"));
        require(ref.equals(r.example)||second,404,"DOCUMENT_NOT_FOUND");
        String order=second?"SO-1002":"SO-1001",sku=second?"B-200":"B-100";
        int total=second?89:198;
        Object data=switch(r.id){
            case "orders" -> of("orderNo",ref,"state",second?"已签收":"运输中","amount",of("total",total,"currency",currency),
                    "items",second?1:2,"buyer",second?"M***":"A***");
            case "shipments" -> of("trackingNo",ref,"carrier","Demo Express","state",second?"已签收":"运输中",
                    "lastEvent",of("city",site.equals("QA")?"多哈":"利雅得","at",second?"2026-06-09T08:30:00Z":"2026-06-08T11:20:00Z"));
            case "returns" -> of("returnNo",ref,"orderNo",order,"reason",second?"尺码不符":"外包装破损",
                    "stage",second?"已退款":"等待入库","refund",second?89:0);
            case "payments" -> of("paymentNo",ref,"orderNo",order,"method",second?"CARD":"COD",
                    "paid",second?total:0,"settled",second,"currency",currency);
            case "purchase" -> of("poNo",ref,"sku",sku,"ordered",100,"received",second?100:68,
                    "pending",second?0:32,"warehouse",warehouse);
            case "prices" -> of("sku",sku,"listPrice",second?89:129,"salePrice",second?89:99,"currency",currency,"promotion",!second);
            case "batches" -> of("batchNo",ref,"sku",sku,"warehouse",warehouse,"reserved",second?0:3,
                    "available",second?0:quantity,"inspectBy",second?"2027-03-10":"2027-03-01");
            default -> throw new Failure(404,"NOT_FOUND");
        };
        return of("code","000000","message","OK","requestId",token(),"timestamp",now,"site",site,"data",data);
    }
}
