package dev.bearmcp;

import java.util.*;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class Gateway {
    private static final Logger audit = LoggerFactory.getLogger("dev.bearmcp.audit");
    private final Supplier<Grant> grants;
    private final AnalyticsAgent agent;

    Gateway(Supplier<Grant> grants, AnalyticsAgent agent) {
        this.grants = grants;
        this.agent = agent;
    }

    record Result(boolean error, Map<String, Object> body) {}

    Map<Capability, Set<String>> discover() {
        var grant = grants.get();
        var found = new EnumMap<Capability, Set<String>>(Capability.class);
        for (Capability tool : Capability.values()) {
            var sites = grant.sites(tool);
            if (!sites.isEmpty()) found.put(tool, sites);
        }
        return found;
    }

    Result call(Capability tool, Map<String, Object> args) {
        var trace = UUID.randomUUID().toString();
        long start = System.nanoTime();
        String status = "UNAVAILABLE";
        try {
            if (args == null || !args.keySet().equals(Set.of("site", tool.parameter))
                    || !(args.get("site") instanceof String site)
                    || !(args.get(tool.parameter) instanceof String value)
                    || !tool.options.contains(value)) {
                status = "INVALID_INPUT";
                return failure(status, trace);
            }
            // Discovery is not authorization. Never use the cached list as the decision.
            if (!grants.get().sites(tool).contains(site)) {
                status = "FORBIDDEN";
                return failure(status, trace);
            }
            var data = switch (tool) {
                case INVENTORY -> Map.of("site", site, "sku", value, "available",
                        value.equals("B-100") ? 24 : 0, "snapshot", "current_demo");
                case ANALYTICS -> agent.ask(site, value);
                case COD -> Map.of("site", site, "batch", value, "currency", "SAR",
                        "expected", 1000, "matched", 700, "difference", 300, "status", "REVIEW");
            };
            var result = new Result(false, Map.of("demo", true, "traceId", trace, "data", data));
            status = "OK";
            return result;
        } catch (RuntimeException unavailable) {
            // Do not forward provider error details or input into the model or audit log.
            return failure("UNAVAILABLE", trace);
        } finally {
            audit.info("trace={} tool={} status={} elapsedUs={}", trace, tool.id, status,
                    (System.nanoTime() - start) / 1000);
        }
    }

    private Result failure(String reason, String trace) {
        return new Result(true, Map.of("error", reason, "traceId", trace));
    }
}
