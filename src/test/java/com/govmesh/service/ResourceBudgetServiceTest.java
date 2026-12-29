package com.govmesh.service;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResourceBudgetServiceTest {
    private final ResourceBudgetService budget=new ResourceBudgetService();
    @Test void reservationMustFitRemainingBudget(){
        assertTrue(budget.canReserve(3000,1000,2000));
        assertFalse(budget.canReserve(3000,1000,2001));
    }
    @Test void unknownUsageIsChargedConservatively(){
        assertEquals(2000,budget.reconcile(500,null,1500));
        assertEquals(800,budget.reconcile(500,300,1500));
    }
}
