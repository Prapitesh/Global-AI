package com.govmesh.routing;
import com.govmesh.dto.TaskRequest;
import com.govmesh.provider.ModelGateway;
import com.govmesh.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import java.util.*;
import com.govmesh.model.WorkflowData.ModelProfile;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelRouterTest {
    private TaskRequest task(String privacy,String preference) {
        return new TaskRequest("JAVA_SECOND_LARGEST","EASY",preference,privacy,"test",5000,2,20000);
    }
    private final ModelGateway.Model cloud=new ModelGateway.Model("cloud","Cloud","test",false,true);
    private final ModelGateway.Model local=new ModelGateway.Model("local","Local","test",true,true);
    private ModelProfile profile(int passed,int samples,int completed,int calls,long latency) {
        return new ModelProfile("model","EASY",samples,passed,completed,calls,latency);
    }
    @Test void offlineExcludesCloud() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile("local","EASY")).thenReturn(profile(1,1,1,1,1000));
        assertEquals("local",new ModelRouter(repo).select(List.of(cloud,local),task("OFFLINE","QUALITY"),"").orElseThrow().model().id());
        verify(repo,never()).profile("cloud","EASY");
    }
    @Test void qualityAndSpeedCanChooseDifferentModels() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile("cloud","EASY")).thenReturn(profile(20,20,20,20,200000));
        when(repo.profile("local","EASY")).thenReturn(profile(12,20,20,20,2000));
        var router=new ModelRouter(repo);
        assertEquals("cloud",router.select(List.of(cloud,local),task("ANY","QUALITY"),"").orElseThrow().model().id());
        assertEquals("local",router.select(List.of(cloud,local),task("ANY","SPEED"),"").orElseThrow().model().id());
    }
    @Test void fallbackAvoidsPreviousModel() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile(anyString(),eq("EASY"))).thenReturn(profile(0,0,0,0,0));
        assertEquals("local",new ModelRouter(repo).select(List.of(cloud,local),task("ANY","QUALITY"),"cloud").orElseThrow().model().id());
    }
    @Test void noEligibleModelReturnsEmpty() {
        assertTrue(new ModelRouter(mock(WorkflowRepository.class)).select(List.of(cloud),task("OFFLINE","QUALITY"),"").isEmpty());
    }
    @Test void decisionExplainsScoresAndPrivacyExclusions() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile("local","EASY")).thenReturn(profile(1,2,2,3,2000));
        var decision=new ModelRouter(repo).select(List.of(cloud,local),task("OFFLINE","SPEED"),"").orElseThrow();
        assertTrue(decision.detail().contains("local="));
        assertTrue(decision.detail().contains("Q="));
        assertTrue(decision.detail().contains("excluded=offline privacy"));
        assertTrue(decision.detail().contains("selected=local"));
    }
    @Test void averageLatencyUsesCompletedCallsNotFailedCalls() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile("cloud","EASY")).thenReturn(profile(0,0,1,10,10000));
        when(repo.profile("local","EASY")).thenReturn(profile(0,0,1,1,2000));
        var decision=new ModelRouter(repo).select(List.of(cloud,local),task("ANY","SPEED"),"").orElseThrow();
        assertTrue(decision.detail().contains("cloud=0.300"),decision.detail());
        assertTrue(decision.detail().contains("local=0.553"),decision.detail());
        assertEquals("local",decision.model().id());
    }
    @Test void economyPreferenceDisclosesThatCostEvidenceIsNeutral() {
        var repo=mock(WorkflowRepository.class);
        when(repo.profile(anyString(),eq("EASY"))).thenReturn(profile(1,2,2,3,2000));
        var decision=new ModelRouter(repo).select(List.of(cloud,local),task("ANY","ECONOMY"),"").orElseThrow();
        assertTrue(decision.detail().contains("E=0.500"),decision.detail());
        assertTrue(decision.detail().contains("E is neutral because comparable model prices are unavailable"),decision.detail());
    }
    @Test void economyUsesComparableConfiguredPricesAndDisclosesEstimate(){
        var repo=mock(WorkflowRepository.class);
        when(repo.profile(anyString(),eq("EASY"))).thenReturn(profile(1,2,2,3,2000));
        var prices=new PricingCatalog("2026-12-28","cloud=10/20;local=0.1/0.2");
        var decision=new ModelRouter(repo,prices).select(List.of(cloud,local),task("ANY","ECONOMY"),"").orElseThrow();
        assertEquals("local",decision.model().id());
        assertTrue(decision.detail().contains("pricing_as_of=2026-12-28"));
        assertTrue(decision.detail().contains("configured scenario cost estimate"));
    }
}
