package dev.bearmcp;

import dev.bearmcp.contract.ToolHandler;
import dev.bearmcp.tools.analytics.AnalyticsAgent;
import dev.bearmcp.tools.cod.Reconciliation;
import dev.bearmcp.tools.inventory.Inventory;
import java.util.Map;

/** One composition root for both transports. Never register production credentials here. */
final class DemoAssembly {
    static Gateway create(String profile) {
        var grant = Grant.demo(profile);
        return new Gateway(() -> grant, handlers(new AnalyticsAgent.Fixture()));
    }

    static Map<Capability, ToolHandler> handlers(AnalyticsAgent agent) {
        return Map.of(Capability.INVENTORY, new Inventory(), Capability.ANALYTICS, agent,
                      Capability.COD, new Reconciliation());
    }
}
