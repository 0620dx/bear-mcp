package dev.bearmcp.release;

import java.util.*;
import static dev.bearmcp.release.LocalApi.require;

/** Requests are charged per test identity, not per browser session. */
final class CallBudget {
    private final Map<String,Deque<Long>> windows = new HashMap<>();
    private final Map<String,Integer> running = new HashMap<>();
    final int limit;
    CallBudget(int limit) {
        if(limit<1 || limit>10000) throw new IllegalArgumentException("BEAR_CALLS_PER_MINUTE: 1..10000");
        this.limit=limit;
    }
    synchronized void enter(String user,long now) {
        var times=windows.computeIfAbsent(user,k->new ArrayDeque<>());
        while (!times.isEmpty() && now-times.getFirst() >= 60_000) times.removeFirst();
        require(times.size()<limit,429,"RATE_LIMIT");
        require(running.getOrDefault(user,0)<2,429,"BUSY");
        times.addLast(now);
        running.merge(user,1,Integer::sum);
    }
    synchronized void leave(String user) { running.merge(user,-1,Integer::sum); }
}
