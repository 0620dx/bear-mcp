package dev.bearmcp.contract;

import java.util.Map;

/** Single-parameter read-only fixture contract. Gateway checks input and site before dispatch. */
@FunctionalInterface
public interface ToolHandler {
    Map<String, Object> execute(String site, String value);
}
