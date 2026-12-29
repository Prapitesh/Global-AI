package com.govmesh.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RateLimiterTest {
    @Test
    void enforcesGeneralAndMutationLimitsPerClient() {
        var limiter=new RateLimiter(3,1);
        long now=1_700_000_000_000L;
        assertTrue(limiter.check("a",false,now).allowed());
        assertTrue(limiter.check("a",false,now).allowed());
        assertTrue(limiter.check("a",true,now).allowed());
        assertFalse(limiter.check("a",true,now).allowed());
        assertFalse(limiter.check("a",false,now).allowed());
        assertTrue(limiter.check("b",false,now).allowed());
        assertTrue(limiter.check("b",true,now).allowed());
    }

    @Test
    void windowResetsAtNextMinute() {
        long minuteStart=Math.floorDiv(1_700_000_040_123L,60_000L)*60_000L;
        var limiter=new RateLimiter(1,1);
        assertTrue(limiter.check("a",false,minuteStart).allowed());
        var denied=limiter.check("a",false,minuteStart+59_999);
        assertFalse(denied.allowed());
        assertEquals(1,denied.retryAfterSeconds());
        assertTrue(limiter.check("a",false,minuteStart+60_000).allowed());
    }

    @Test
    void retryAfterIsPositiveAndBounded() {
        assertEquals(60,RateLimiter.retryAfter(0));
        assertEquals(59,RateLimiter.retryAfter(1_000));
        assertEquals(30,RateLimiter.retryAfter(30_000));
        assertEquals(1,RateLimiter.retryAfter(59_999));
    }

    @Test
    void trackedClientsAreBoundedAndStaleEntriesPurged() {
        var limiter=new RateLimiter(10,10);
        long now=1_700_000_000_000L;
        for(int i=0;i<10_000;i++)assertTrue(limiter.check("client-"+i,false,now).allowed());
        assertEquals(10_000,limiter.trackedClients());
        assertFalse(limiter.check("overflow",false,now).allowed());
        assertTrue(limiter.check("client-0",false,now).allowed());
        assertTrue(limiter.check("overflow",false,now+60_000).allowed());
    }

    @Test
    void rejectsNonPositiveLimits() {
        assertThrows(IllegalArgumentException.class,()->new RateLimiter(0,1));
        assertThrows(IllegalArgumentException.class,()->new RateLimiter(1,0));
    }
}
