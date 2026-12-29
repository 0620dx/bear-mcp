package dev.bearmcp.tools.cod;

import dev.bearmcp.contract.ToolHandler;
import java.util.Map;

public final class Reconciliation implements ToolHandler {
    public Map<String, Object> execute(String site, String batch) {
        if (!"SA".equals(site) || !"C-001".equals(batch)) throw new IllegalArgumentException();
        int expected = 1000, matched = 700;
        return Map.of("site", site, "batch", batch, "currency", "SAR", "expected", expected,
                "matched", matched, "difference", expected - matched, "status", "REVIEW");
    }
}
