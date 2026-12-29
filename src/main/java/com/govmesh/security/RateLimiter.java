package com.govmesh.security;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded in-memory fixed-window rate limiter (per client, one-minute windows).
 * Per-instance only: a multi-instance deployment needs a shared limiter at the gateway/store.
 */
public final class RateLimiter {
    private static final int MAX_TRACKED_CLIENTS = 10_000;
    private static final long WINDOW_MILLIS = 60_000L;

    private final int generalLimit;
    private final int mutationLimit;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private volatile long currentMinute = Long.MIN_VALUE;

    public RateLimiter(int generalLimit,int mutationLimit){
        if(generalLimit<1||mutationLimit<1)throw new IllegalArgumentException("Rate limits must be positive");
        this.generalLimit=generalLimit;
        this.mutationLimit=mutationLimit;
    }

    public record Decision(boolean allowed,long retryAfterSeconds){}

    public Decision check(String client,boolean mutation,long nowMillis){
        long minute=Math.floorDiv(nowMillis,WINDOW_MILLIS);
        purge(minute);
        Window window=windows.get(client);
        if(window==null){
            if(windows.size()>=MAX_TRACKED_CLIENTS)return new Decision(false,retryAfter(nowMillis));
            window=windows.computeIfAbsent(client,key->new Window());
        }
        boolean allowed=window.tryAcquire(minute,mutation,generalLimit,mutationLimit);
        return allowed?new Decision(true,0):new Decision(false,retryAfter(nowMillis));
    }

    public static long retryAfter(long nowMillis){
        return Math.max(1L,60L-Math.floorMod(nowMillis,WINDOW_MILLIS)/1000L);
    }

    int trackedClients(){return windows.size();}

    private void purge(long minute){
        if(minute==currentMinute)return;
        synchronized(this){
            if(minute==currentMinute)return;
            windows.entrySet().removeIf(entry->entry.getValue().isStale(minute));
            currentMinute=minute;
        }
    }

    private static final class Window {
        private long minute=Long.MIN_VALUE;
        private int general;
        private int mutations;

        synchronized boolean tryAcquire(long nowMinute,boolean mutation,int generalLimit,int mutationLimit){
            if(minute!=nowMinute){minute=nowMinute;general=0;mutations=0;}
            if(general+1>generalLimit||(mutation&&mutations+1>mutationLimit))return false;
            general++;
            if(mutation)mutations++;
            return true;
        }

        synchronized boolean isStale(long nowMinute){return minute!=nowMinute;}
    }
}
