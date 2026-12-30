package dev.bearmcp.release;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.bearmcp.release.LocalApi.*;

final class BrowserReplay {
    private static final Semaphore SLOT=new Semaphore(1);
    private static final Path HOME=Path.of(System.getenv().getOrDefault("BEAR_BROWSER_AGENT_HOME","../Browser-Agent")).toAbsolutePath();
    static boolean configured(){
        return Files.isRegularFile(HOME.resolve("src/engine.js")) &&
                Files.isRegularFile(HOME.resolve("node_modules/playwright/package.json")) &&
                Files.isRegularFile(Path.of("scripts/browser_runner.mjs"));
    }
    static JsonNode run(HubSources.Endpoint ep){
        require(configured(),503,"RUNNER_OFFLINE");
        require(SLOT.tryAcquire(),429,"RUNNER_BUSY");
        Process child=null;
        try{
            var builder=new ProcessBuilder("node","scripts/browser_runner.mjs",HOME.toString());
            builder.environment().keySet().removeIf(k->!Set.of("PATH","SYSTEMROOT","WINDIR","TEMP","TMP","TMPDIR",
                    "USERPROFILE","LOCALAPPDATA","PROGRAMFILES","PROGRAMFILES(X86)","HOME","LANG","PLAYWRIGHT_BROWSERS_PATH")
                    .contains(k.toUpperCase(Locale.ROOT)));
            child=builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try(var out=child.getOutputStream()){out.write(JSON.writeValueAsBytes(ep));}
            if(!child.waitFor(28,TimeUnit.SECONDS)) throw new Failure(504,"REPLAY_TIMEOUT");
            require(child.exitValue()==0,502,"REPLAY_FAILED");
            var result=JSON.readTree(child.getInputStream().readNBytes(32769));
            require(result.isObject() && result.path("runId").asText().matches("[0-9a-f-]{36}"),502,"REPLAY_FAILED");
            return result;
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new Failure(503,"REPLAY_FAILED");}
        catch(IOException e){throw new Failure(503,"RUNNER_OFFLINE");}
        finally{
            if(child!=null && child.isAlive()){
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
            SLOT.release();
        }
    }
}
