package dev.bearmcp.tools.analytics;

import dev.bearmcp.contract.ToolHandler;
import java.util.List;
import java.util.Map;

/** Replace this port with an authorized analytics service, not a raw SQL endpoint. */
public interface AnalyticsAgent extends ToolHandler {
    Map<String, Object> ask(String site, String question);

    default Map<String, Object> execute(String site, String value) {
        return ask(site, value);
    }

    final class Fixture implements AnalyticsAgent {
        @Override
        public Map<String, Object> ask(String site, String question) {
            if (!site.equals("SA") || !question.equals("compare_weekly_gmv")) {
                throw new IllegalArgumentException("Unsupported fixture");
            }
            return Map.of("site", site, "currency", "SAR", "metric", "gmv",
                    "baseline", "2026-09-07/2026-09-13", "period", "2026-09-14/2026-09-20",
                    "channels", List.of(
                        Map.of("channel", "app", "prior", 100000, "current", 80000),
                        Map.of("channel", "web", "prior", 50000, "current", 55000)),
                    "delta", -15000, "changePct", -10,
                    "warning", "未提供历史库存，不能将销售下降归因于缺货。");
        }
    }
}
