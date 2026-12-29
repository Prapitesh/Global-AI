package com.govmesh.routing;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class PricingCatalogTest {
    @Test
    void estimatesCostOnlyWhenBothUsageAndDatedRatesAreKnown(){
        var catalog=new PricingCatalog("2026-12-28","model=2/8");
        var estimate=catalog.estimate("model",1000,100);
        assertEquals(new BigDecimal("0.0028000000"),estimate.usd());
        assertEquals("2026-12-28",estimate.asOf().toString());
        assertNull(catalog.estimate("model",null,100));
        assertNull(catalog.estimate("unpriced",1000,100));
    }

    @Test
    void rejectsUndatedOrMalformedPricing(){
        assertThrows(IllegalStateException.class,()->new PricingCatalog("","model=1/2"));
        assertThrows(IllegalStateException.class,()->new PricingCatalog("2026-12-28","model=bad/2"));
    }
}
