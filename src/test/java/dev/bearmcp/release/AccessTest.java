package dev.bearmcp.release;

import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccessTest {
    @Test void oldCatalogLoadsWithoutPriorApprovals(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("catalog.json"), """
                {"connection":"Demo","tools":{"stock_live":{"name":"stock_live","description":"demo",
                "siteKey":"site","skuKey":"sku","audience":"both","status":"LIVE",
                "fields":{"sellable":"available","asOf":"as_of"}}}}
                """);
        var catalog = new Catalog(dir);
        assertEquals(Access.Policy.initial(),catalog.snapshot().policy());
        catalog.update(p -> p.assign("lin","warehouse"));
        var saved = new Catalog(dir).snapshot();
        assertEquals("warehouse",saved.policy().roles().get("lin"));
        assertTrue(saved.tools().get("stock_live").live());
    }

    @Test void grantIsBoundToIdentitySiteAndExpiry() {
        var tool = new Catalog.Tool("stock_review","test","site","sku","approval",Map.of(),"LIVE");
        var pending = Access.Policy.initial().apply("lin","SA",tool.name(),"check",60,100);
        var id = pending.applications().get(0).id();
        var active = pending.decide(id,"APPROVED",1,"ok",200);
        assertEquals(0,pending.permittedUntil(tool,"lin","SA",201));
        assertEquals(0,active.permittedUntil(tool,"mei","SA",201));
        assertEquals(0,active.permittedUntil(tool,"lin","QA",201));
        assertEquals(60200,active.permittedUntil(tool,"lin","SA",60199));
        assertEquals(0,active.permittedUntil(tool,"lin","SA",60200));
        assertThrows(LocalApi.Failure.class,()->active.decide(id,"APPROVED",1,"again",60200));
        assertEquals(2,active.apply("lin","SA",tool.name(),"again",60,60200).applications().size());
    }

    @Test void rateLimitRollsAndBusyRequestsAreNotCharged() {
        var budget = new CallBudget(3);
        budget.enter("lin",100);
        budget.enter("lin",101);
        assertEquals("BUSY",assertThrows(LocalApi.Failure.class,()->budget.enter("lin",102)).code);
        budget.leave("lin");
        budget.enter("lin",103);
        budget.leave("lin");
        assertEquals("RATE_LIMIT",assertThrows(LocalApi.Failure.class,()->budget.enter("lin",60099)).code);
        budget.enter("mei",60099);
        budget.enter("lin",60100);
    }
}
