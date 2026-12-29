package dev.bearmcp.tools.inventory;

import dev.bearmcp.contract.ToolHandler;
import java.util.Map;

public final class Inventory implements ToolHandler {
    private static final Map<String, Integer> SA = Map.of("B-100", 24, "B-200", 0);

    public Map<String, Object> execute(String site, String sku) {
        if (!"SA".equals(site) || !SA.containsKey(sku)) throw new IllegalArgumentException();
        return Map.of("site", site, "sku", sku, "available", SA.get(sku), "snapshot", "current_demo");
    }
}
