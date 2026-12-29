package dev.bearmcp;

import java.util.*;

/** Boundary for local testing only. Profiles are synthetic fixtures, not authenticated users. */
public final class DemoSession {
    public static final List<String> PROFILES = List.of("ops", "analyst", "split", "finance");
    private final Gateway gateway;

    public DemoSession(String profile) {
        gateway = DemoAssembly.create(profile);
    }

    public record Tool(String name, String description, Set<String> sites,
                       String parameter, List<String> options) {}

    public List<Tool> tools() {
        return gateway.discover().entrySet().stream().map(e -> {
            var c = e.getKey();
            return new Tool(c.id, c.description, e.getValue(), c.parameter, c.options);
        }).toList();
    }

    public Map<String, Object> call(String name, Map<String, Object> args) {
        for (var c : Capability.values()) {
            if (c.id.equals(name)) return gateway.call(c, args).body();
        }
        return Map.of("error", "NOT_FOUND");
    }
}
