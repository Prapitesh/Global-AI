package com.govmesh.service;

import com.govmesh.dto.TaskRequest;
import com.govmesh.enums.WorkflowStatus;
import com.govmesh.exception.IdempotencyConflictException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.NONE,properties="govmesh.worker-enabled=false")
@ActiveProfiles("demo")
class WorkflowPersistenceServiceTest {
    @Autowired WorkflowPersistenceService persistence;
    @Autowired JdbcTemplate db;

    private TaskRequest request(String difficulty,String prompt) {
        return new TaskRequest("JAVA_SECOND_LARGEST",difficulty,"SPEED","OFFLINE",prompt,5000,2,20000);
    }

    @Test void failedContractRollsBackWorkflowInsert() {
        String id=UUID.randomUUID().toString();
        assertThrows(DataIntegrityViolationException.class,()->persistence.create(id,id,request("x".repeat(50),"test"),true));
        assertEquals(0,db.queryForObject("select count(*) from workflows where id=?",Integer.class,id));
        assertEquals(0,db.queryForObject("select count(*) from budget_ledger where workflow_id=?",Integer.class,id));
    }

    @Test void idempotencyReturnsSameContractAndRejectsChangedPayload() {
        String id=UUID.randomUUID().toString();
        TaskRequest task=request("EASY","original");
        persistence.create(id,id,task,true);
        assertEquals(id,persistence.existingContract(id,task).orElseThrow());
        assertThrows(IdempotencyConflictException.class,()->persistence.existingContract(id,request("EASY","changed")));
        assertEquals(5000,persistence.status(id,true).budget().maxTokens());
        assertEquals(id,persistence.claimNext().orElseThrow().id());
        persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
    }

    @Test void namedOwnersCannotReadAnotherOwnersWorkflow(){
        String id=UUID.randomUUID().toString();
        persistence.create(id,id,request("EASY","owner scope"),true,"alice");
        assertThrows(java.util.NoSuchElementException.class,()->persistence.status(id,true,"bob",false));
        assertThrows(IdempotencyConflictException.class,()->persistence.existingContract(id,request("EASY","owner scope"),"bob"));
        assertEquals(id,persistence.status(id,true,"alice",false).id());
        assertEquals(id,persistence.status(id,true,"admin",true).id());
        persistence.claimNext().orElseThrow();
        persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
    }

    @Test void failedAttemptRollsBackReservationAndRoutingEvents() {
        String id=UUID.randomUUID().toString();
        persistence.create(id,id,request("EASY","test"),true);
        assertEquals(id,persistence.claimNext().orElseThrow().id());
        assertThrows(DataIntegrityViolationException.class,()->persistence.beginAttempt(id,UUID.randomUUID().toString(),1,"missing-model",1500,"test"));
        var status=persistence.status(id,true);
        assertEquals(WorkflowStatus.RECEIVED,status.status());
        assertEquals(0,status.budget().reserved());
        assertEquals(2,persistence.events(id).size());
        persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
    }

    @Test void providerCandidateStoresArtifactHash(){
        String id=UUID.randomUUID().toString();
        TaskRequest task=request("EASY","hash me");
        persistence.create(id,id,task,true);
        persistence.claimNext().orElseThrow();
        String aid=UUID.randomUUID().toString();
        persistence.beginAttempt(id,aid,1,"ollama",1500,"routing");
        String code="public class Candidate { public static int secondLargest(int[] a){return 0;} }";
        persistence.providerCompleted(id,aid,"ollama",task,42,new com.govmesh.provider.ModelGateway.Reply(code,60,12));
        var attempt=persistence.status(id,true).attempts().get(0);
        assertEquals("VERIFYING",attempt.status().name());
        assertEquals(code,attempt.candidate());
        assertEquals(WorkflowPersistenceService.sha256(code),attempt.artifactSha256());
        assertEquals(64,attempt.artifactSha256().length());
        persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
    }

    @Test void providerUsageSplitAndPriceArePersistedWithoutAffectingBudgetTotals(){
        String id=UUID.randomUUID().toString();
        TaskRequest task=request("EASY","priced usage");
        persistence.create(id,id,task,true);
        persistence.claimNext().orElseThrow();
        String aid=UUID.randomUUID().toString();
        persistence.beginAttempt(id,aid,1,"ollama",1500,"routing");
        String code="candidate";
        var reply=new com.govmesh.provider.ModelGateway.Reply(code,10,7,3,new java.math.BigDecimal("0.0001000000"),
                java.time.LocalDate.parse("2026-12-28"),12);
        persistence.providerCompleted(id,aid,"ollama",task,10,reply);
        var attempt=persistence.status(id,true).attempts().get(0);
        assertEquals(10,attempt.usedTokens());
        assertEquals(7,attempt.inputTokens());
        assertEquals(3,attempt.outputTokens());
        assertEquals(new java.math.BigDecimal("0.0001000000"),attempt.estimatedCostUsd());
        assertEquals(java.time.LocalDate.parse("2026-12-28"),attempt.pricingAsOf());
        persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
    }

    @Test void concurrentSubmissionAndClaimAreExclusive() throws Exception {
        String key=UUID.randomUUID().toString();
        var task=request("EASY","concurrent");
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var a=pool.submit(()->persistence.enqueue(key,task,true));
            var b=pool.submit(()->persistence.enqueue(key,task,true));
            String id=a.get();assertEquals(id,b.get());
            var c=pool.submit(()->persistence.claimNext());
            var d=pool.submit(()->persistence.claimNext());
            assertEquals(1,java.util.stream.Stream.of(c.get(),d.get()).filter(java.util.Optional::isPresent).count());
            persistence.terminal(id,WorkflowStatus.CANCELLED,"test cleanup");
        }
    }

    @Test void concurrentQueueSubmissionsAreBoundedAndDrainAfterRecovery() throws Exception{
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(10)){
            var submissions=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for(int i=0;i<10;i++){
                final int index=i;
                submissions.add(pool.submit(()->{
                    try{
                        String id=UUID.randomUUID().toString();
                        persistence.enqueue(id,request("EASY","bounded queue "+index),true,"load-test");
                        return true;
                    }catch(IllegalStateException full){
                        return false;
                    }
                }));
            }
            assertEquals(8,submissions.stream().filter(future->{
                try{return future.get();}catch(Exception error){throw new IllegalStateException(error);}
            }).count());
        }
        assertEquals(8,persistence.queueDepth().pending());
        assertThrows(IllegalStateException.class,()->persistence.enqueue(UUID.randomUUID().toString(),
                request("EASY","over capacity"),true,"load-test"));
        for(int i=0;i<8;i++){
            var claim=persistence.claimNext().orElseThrow();
            persistence.terminal(claim.id(),WorkflowStatus.CANCELLED,"test cleanup");
        }
        assertEquals(0,persistence.queueDepth().pending());
    }
}
