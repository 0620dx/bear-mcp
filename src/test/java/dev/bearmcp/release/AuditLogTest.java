package dev.bearmcp.release;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static dev.bearmcp.release.LocalApi.JSON;

class AuditLogTest {
    @TempDir Path dir;

    @Test void migrateOnceAndFindOlderTraces() throws Exception {
        String id = UUID.randomUUID().toString();
        var legacy = dir.resolve("calls.jsonl");
        var line = JSON.createObjectNode().put("traceId", id).put("status", "OK").put("token","omit");
        Files.writeString(legacy, line + "\n" + line + "\n");
        var log = new AuditLog(dir);
        assertEquals(1, JSON.valueToTree(log.read("")).path("entries").size());
        for(int n=0; n<60; n++)
            log.append(JSON.createObjectNode().put("traceId", UUID.randomUUID().toString()));
        Files.writeString(legacy, "not read again");
        var reopened = new AuditLog(dir);
        var last = JSON.valueToTree(reopened.read("")).path("entries");
        assertEquals(60, last.size());
        assertFalse(last.toString().contains(id));
        var old = JSON.valueToTree(reopened.read(id));
        assertEquals("OK",old.path("status").asText());
        assertFalse(old.has("token"));
    }

    @Test void failedMigrationCanBeRetriedWithoutPartialData() throws Exception {
        var legacy = dir.resolve("calls.jsonl");
        Files.writeString(legacy, "{\"traceId\":\"" + UUID.randomUUID() + "\"}\n{}\n");
        assertThrows(IOException.class, () -> new AuditLog(dir));
        Files.writeString(legacy, "");
        assertEquals(0, JSON.valueToTree(new AuditLog(dir).read("")).path("entries").size());
    }
}
