package dev.bearmcp;

import java.util.List;
import java.util.Set;

enum Capability {
    INVENTORY("inventory_lookup", "查询样例 SKU 的当前站点可售库存，不提供历史库存。",
            "sku", List.of("B-100", "B-200"), Set.of("inventory.read")),
    ANALYTICS("ask_business_data", "经营问数演示：只支持样例周 GMV 渠道对比，不用于订单明细或实时库存。",
            "question", List.of("compare_weekly_gmv"), Set.of("analytics.gmv.read")),
    COD("cod_reconcile", "核对示例 COD 批次的应结金额和已入账金额，只读，不发起催收。",
            "batch", List.of("C-001"), Set.of("order.read", "finance.cod.read", "carrier.read"));

    final String id;
    final String description;
    final String parameter;
    final List<String> options;
    final Set<String> required;

    Capability(String id, String description, String parameter, List<String> options, Set<String> required) {
        this.id = id;
        this.description = description;
        this.parameter = parameter;
        this.options = options;
        this.required = required;
    }
}
