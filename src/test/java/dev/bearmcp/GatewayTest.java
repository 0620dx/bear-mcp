package dev.bearmcp;

import dev.bearmcp.tools.analytics.AnalyticsAgent;
import static dev.bearmcp.DemoAssembly.handlers;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static dev.bearmcp.Capability.*;
import static org.junit.jupiter.api.Assertions.*;

class GatewayTest {
    private static final Map<String, Object> QUERY = Map.of("question", "compare_weekly_gmv", "site", "SA");
    private final AtomicReference<Grant> grant = new AtomicReference<>(Grant.demo("analyst"));
    private final Gateway gateway = new Gateway(grant::get, handlers(new AnalyticsAgent.Fixture()));

    @Test void roleNarrowsDiscovery() {
        grant.set(Grant.demo("ops"));
        assertEquals(Set.of(INVENTORY), gateway.discover().keySet());
    }

    @Test void tokenNarrowsDiscoveryAndCalls() {
        assertEquals(Set.of(INVENTORY, ANALYTICS), gateway.discover().keySet());
        assertEquals("FORBIDDEN", gateway.call(COD, Map.of("site", "SA", "batch", "C-001")).body().get("error"));
    }

    @Test void differentSitesCannotCompose() {
        grant.set(Grant.demo("split"));
        assertFalse(gateway.discover().containsKey(COD));
    }

    @Test void commonSiteAllowsReconciliation() {
        grant.set(Grant.demo("finance"));
        assertEquals(Set.of("SA"), gateway.discover().get(COD));
        assertFalse(gateway.call(COD, Map.of("site", "SA", "batch", "C-001")).error());
    }

    @Test void withdrawnGrantBlocksPreviouslyDiscoveredTool() {
        assertTrue(gateway.discover().containsKey(ANALYTICS));
        grant.set(Grant.demo("ops"));
        assertEquals("FORBIDDEN", gateway.call(ANALYTICS, QUERY).body().get("error"));
    }

    @Test void crossSiteDeniedBeforeProvider() {
        var never = new Gateway(grant::get, handlers((s, q) -> fail("unexpected provider call")));
        var response = never.call(ANALYTICS, Map.of("site", "QA", "question", "compare_weekly_gmv"));
        assertEquals("FORBIDDEN", response.body().get("error"));
    }

    @Test void unknownArgumentsCannotOverrideIdentity() {
        var args = Map.<String, Object>of("site", "SA", "sku", "B-100", "profile", "finance");
        assertEquals("INVALID_INPUT", gateway.call(INVENTORY, args).body().get("error"));
        assertTrue(gateway.call(INVENTORY, null).error());
        assertTrue(gateway.call(INVENTORY, Map.of("site", "SA", "sku", 100)).error());
    }

    @Test void failureDoesNotDiscloseProviderDetails() {
        var broken = new Gateway(grant::get, handlers((s, q) -> { throw new IllegalStateException("internal detail"); }));
        var result = broken.call(ANALYTICS, QUERY);
        assertEquals("UNAVAILABLE", result.body().get("error"));
        assertFalse(result.body().toString().contains("internal detail"));
    }

    @Test void permissionOutageFailsClosed() {
        var offline = new Gateway(() -> { throw new IllegalStateException(); }, handlers(new AnalyticsAgent.Fixture()));
        assertEquals("UNAVAILABLE", offline.call(ANALYTICS, QUERY).body().get("error"));
    }

    @Test void invalidProfileCannotExpandAccess() {
        assertThrows(IllegalArgumentException.class, () -> Grant.demo("unknown"));
    }
}
