package dev.bearmcp;

import java.util.*;

/** Each source action must be valid in the SAME site. Missing permission means no access. */
record Grant(Set<Capability> role, Set<Capability> token, Map<String, Set<String>> actions) {
    Grant {
        role = Set.copyOf(role);
        token = Set.copyOf(token);
        var snapshot = new HashMap<String, Set<String>>();
        actions.forEach((key, value) -> snapshot.put(key, Set.copyOf(value)));
        actions = Map.copyOf(snapshot);
    }

    Set<String> sites(Capability tool) {
        if (!role.contains(tool) || !token.contains(tool)) return Set.of();
        var common = new TreeSet<>(Set.of("SA", "QA"));
        for (String action : tool.required) common.retainAll(actions.getOrDefault(action, Set.of()));
        return Collections.unmodifiableSet(common);
    }

    // Local fixtures only. The process owner selects a profile, not an MCP argument.
    static Grant demo(String profile) {
        var sa = Set.of("SA");
        var all = EnumSet.allOf(Capability.class);
        var actions = Map.of(
                "inventory.read", sa, "analytics.gmv.read", sa, "order.read", sa,
                "finance.cod.read", profile.equals("split") ? Set.of("QA") : sa,
                "carrier.read", sa);
        return switch (profile) {
            case "ops" -> new Grant(Set.of(Capability.INVENTORY), all, actions);
            case "analyst" -> new Grant(all, Set.of(Capability.INVENTORY, Capability.ANALYTICS), actions);
            case "finance", "split" -> new Grant(all, all, actions);
            default -> throw new IllegalArgumentException("Unknown BEAR_DEMO_PROFILE");
        };
    }
}
