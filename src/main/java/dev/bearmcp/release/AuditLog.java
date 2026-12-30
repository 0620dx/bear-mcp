package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static dev.bearmcp.release.LocalApi.*;

/** Local, append-only trace index. Never store tokens, SKU inputs or upstream bodies here. */
final class AuditLog {
    private final String url;
    private static final String INSERT="INSERT INTO calls(trace_id,event) VALUES(?,?)";
    AuditLog(Path directory) throws IOException {
        url="jdbc:sqlite:"+directory.resolve("audit.db").toAbsolutePath();
        try(var db=DriverManager.getConnection(url); var schema=db.createStatement()) {
            schema.execute("CREATE TABLE IF NOT EXISTS calls(seq INTEGER PRIMARY KEY, trace_id TEXT NOT NULL UNIQUE, event TEXT NOT NULL)");
            var legacy=directory.resolve("calls.jsonl");
            if(Files.exists(legacy)) {
                try(var version=schema.executeQuery("PRAGMA user_version")) {
                    if(version.next() && version.getInt(1)>=1) return;
                }
                db.setAutoCommit(false);
                try(var lines=Files.newBufferedReader(legacy);
                    var insert=db.prepareStatement(INSERT+" ON CONFLICT(trace_id) DO NOTHING")) {
                    for(String line;(line=lines.readLine())!=null;) {
                        if(!line.isBlank()) put(insert,JSON.readTree(line));
                    }
                    schema.execute("PRAGMA user_version=1");
                    db.commit();
                } catch(IOException|SQLException|RuntimeException error) {
                    db.rollback();
                    throw error;
                }
            }
        } catch(SQLException e) {throw new IOException("Audit database initialization failed",e);}
    }

    private static void put(PreparedStatement stmt,JsonNode value) throws IOException,SQLException {
        var clean=JSON.createObjectNode();
        for(String key:List.of("traceId","at","user","tool","site","channel","version","status","elapsedMs","runId","workflowId"))
            if(value.has(key) && value.get(key).isValueNode()) clean.set(key,value.get(key));
        if(!clean.path("traceId").asText().matches("[a-f0-9-]{36}")) throw new IOException("Invalid trace ID");
        stmt.setString(1,clean.get("traceId").asText());
        stmt.setString(2,JSON.writeValueAsString(clean));
        stmt.executeUpdate();
    }

    synchronized void append(Object event) throws IOException {
        try(var db=DriverManager.getConnection(url);var insert=db.prepareStatement(INSERT)){
            put(insert,JSON.valueToTree(event));
        } catch(SQLException e) {throw new IOException("Audit write failed",e);}
    }

    synchronized Object read(String trace) throws IOException {
        boolean recent=trace.isEmpty();
        String sql=recent?"SELECT event FROM calls ORDER BY seq DESC LIMIT 60":"SELECT event FROM calls WHERE trace_id=?";
        try(var db=DriverManager.getConnection(url);var query=db.prepareStatement(sql)) {
            if(!recent) query.setString(1,trace);
            var list=new ArrayList<JsonNode>();
            try(var rows=query.executeQuery()) {
                while(rows.next()) {
                    var event=JSON.readTree(rows.getString(1));
                    if(!recent) return event;
                    list.add(event);
                }
            }
            require(recent,404,"TRACE_NOT_FOUND");
            return Map.of("entries",list);
        } catch(SQLException e) {throw new IOException("Audit read failed",e);}
    }
}
