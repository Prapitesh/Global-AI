package com.govmesh.service;

import com.govmesh.dto.*;
import com.govmesh.enums.AttemptStatus;
import com.govmesh.enums.VerificationOutcome;
import com.govmesh.enums.WorkflowStatus;
import com.govmesh.exception.IdempotencyConflictException;
import com.govmesh.model.WorkflowData.*;
import com.govmesh.provider.ModelGateway;
import com.govmesh.repository.WorkflowRepository;
import com.govmesh.verification.Verifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Short database transactions; never calls an external provider or verifier. */
@Service
public class WorkflowPersistenceService {
    public record Readiness(int databaseCheck,WorkflowRepository.QueueDepth queueDepth,boolean workerEnabled){}
    private final WorkflowRepository repo;
    private final String worker=UUID.randomUUID().toString();
    public WorkflowPersistenceService(WorkflowRepository repo){this.repo=repo;}

    @Transactional
    public void initialize(List<ModelGateway.Model> models){
        repo.lockQueue();
        for(var m:models){
            var prior=repo.modelName(m.id());
            if(prior.isEmpty())repo.insertModel(m.id(),m.provider(),m.name(),m.local());
            else if(!prior.get().equals(m.name())){if(repo.pendingCount()>0)throw new IllegalStateException("Cannot change model while workflows are pending");repo.deleteProfiles(m.id());repo.updateModelName(m.id(),m.name());}
            for(String diff:List.of("EASY","MEDIUM"))if(!repo.profileExists(m.id(),diff))repo.insertProfile(m.id(),diff);
        }

    }
    @Transactional(readOnly=true)
    public Optional<String> existingContract(String key,TaskRequest request){
        return existingContract(key,request,"legacy");
    }
    @Transactional(readOnly=true)
    public Optional<String> existingContract(String key,TaskRequest request,String owner){
        var existing=repo.findByIdempotencyKey(key).stream().findFirst();
        if(existing.isPresent()&&(!owner.equals(repo.ownerId(existing.get()))||!Objects.equals(repo.contract(existing.get()),request)))
            throw new IdempotencyConflictException();
        return existing;
    }
    @Transactional
    public void create(String id,String key,TaskRequest r,boolean fixture){
        create(id,key,r,fixture,"legacy");
    }
    @Transactional
    public void create(String id,String key,TaskRequest r,boolean fixture,String owner){
        repo.insertWorkflow(id,key,owner);
        repo.insertContract(id,r);
        repo.insertBudget(id,r.maxTokens());
        repo.event(id,"RECEIVED",(fixture?"SIMULATED demo contract":"Live contract")+"; orchestrationMode="+r.orchestrationMode());
    }
    @Transactional
    public void beginAttempt(String id,String aid,int number,String model,int reservation,String routing){
        requireOwner(id);
        repo.event(id,"ROUTING",routing);
        transition(id,WorkflowStatus.ROUTED);
        repo.reserve(id,reservation);
        repo.startAttempt(aid,id,number,model);
        transition(id,WorkflowStatus.RUNNING);
    }
    @Transactional
    public void providerFailed(String id,String aid,String model,TaskRequest r,int consumed,boolean fixture){
        requireOwner(id);
        repo.reconcile(id,consumed);
        repo.attemptStatus(aid,AttemptStatus.PROVIDER_ERROR);
        repo.providerFailure(model,r.difficulty());
        if(!fixture)repo.recordBenchmark(UUID.randomUUID().toString(),id,model,r.taskType(),"PROVIDER_ERROR",null);
        repo.event(id,"PROVIDER_ERROR","Provider unavailable or timed out; usage unknown, reservation charged conservatively");
        transition(id,WorkflowStatus.RECOVERING);
    }
    @Transactional
    public void providerCompleted(String id,String aid,String model,TaskRequest r,int consumed,ModelGateway.Reply reply){
        requireOwner(id);
        repo.reconcile(id,consumed);
        repo.candidate(aid,reply.latencyMs(),reply.tokens(),reply.inputTokens(),reply.outputTokens(),
                reply.estimatedCostUsd(),reply.pricingAsOf(),reply.code(),sha256(reply.code()));
        repo.providerSuccess(model,r.difficulty(),reply.latencyMs());
    }
    static String sha256(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException error){throw new IllegalStateException(error);}
    }
    @Transactional
    public void recordVerification(String id,String aid,String model,TaskRequest r,Verifier.Result result,ModelGateway.Reply reply,boolean fixture){
        requireOwner(id);
        var outcome=VerificationOutcome.valueOf(result.outcome());
        repo.insertVerification(UUID.randomUUID().toString(),aid,outcome,result.evidence());
        repo.attemptStatus(aid,AttemptStatus.valueOf(outcome.name()));
        if(!fixture)repo.recordBenchmark(UUID.randomUUID().toString(),id,model,r.taskType(),outcome.name(),reply);
        repo.event(id,"VERIFICATION",outcome+": "+result.evidence());
        if(outcome==VerificationOutcome.PASS||outcome==VerificationOutcome.FAIL)repo.recordQuality(model,r.difficulty(),outcome==VerificationOutcome.PASS);
    }
    private void transition(String id,WorkflowStatus status){repo.updateStatus(id,status);repo.event(id,status.name(),status.name());}
    @Transactional public void state(String id,WorkflowStatus status){requireOwner(id);transition(id,status);}
    @Transactional public void terminal(String id,WorkflowStatus status,String result){requireOwner(id);var budget=repo.budget(id);if(budget.reserved()>0)repo.reconcile(id,budget.consumed()+budget.reserved());repo.updateTerminal(id,status,result);repo.event(id,status.name(),result==null?"":result);}
    @Transactional public void event(String id,String type,String details){requireOwner(id);repo.event(id,type,details);}
    @Transactional public void beginAuxiliaryCall(String id,String callId,String role,String modelId,int reservation,String details){
        requireOwner(id);
        if(repo.budget(id).reserved()!=0)throw new IllegalStateException("A resource reservation is already active");
        repo.reserve(id,reservation);
        repo.startAgentCall(callId,id,role,modelId,details);
        repo.event(id,"AGENT_REVIEW_STARTED",details);
    }
    @Transactional public void beginPlannerCall(String id,String callId,String modelId,int reservation,String details){
        requireOwner(id);
        if(repo.budget(id).reserved()!=0)throw new IllegalStateException("A resource reservation is already active");
        repo.reserve(id,reservation);
        repo.startAgentCall(callId,id,"PLANNER",modelId,details);
        repo.event(id,"AGENT_PLAN_STARTED",details);
    }
    @Transactional public void finishPlannerCall(String id,String callId,int consumed,String status,ModelGateway.Reply reply,Long latencyMs,String details){
        requireOwner(id);
        repo.reconcile(id,consumed);
        repo.finishAgentCall(callId,status,reply==null?null:reply.tokens(),reply==null?null:reply.inputTokens(),
                reply==null?null:reply.outputTokens(),reply==null?null:reply.estimatedCostUsd(),
                reply==null?null:reply.pricingAsOf(),latencyMs,details);
        repo.event(id,status.equals("COMPLETED")?"AGENT_PLAN":"AGENT_PLAN_ERROR",details);
    }
    @Transactional public void finishAuxiliaryCall(String id,String callId,int consumed,String status,ModelGateway.Reply reply,Long latencyMs,String details){
        requireOwner(id);
        repo.reconcile(id,consumed);
        repo.finishAgentCall(callId,status,reply==null?null:reply.tokens(),reply==null?null:reply.inputTokens(),
                reply==null?null:reply.outputTokens(),reply==null?null:reply.estimatedCostUsd(),
                reply==null?null:reply.pricingAsOf(),latencyMs,details);
        repo.event(id,status.equals("COMPLETED")?"AGENT_REVIEW": "AGENT_REVIEW_ERROR",details);
    }
    public boolean cancelled(String id){return repo.cancelled(id);}
    @Transactional(readOnly=true)
    public WorkflowResponse status(String id,boolean fixture){
        var w=repo.findWorkflow(id).orElseThrow(NoSuchElementException::new);
        return new WorkflowResponse(w.id(),w.idemKey(),w.status(),w.createdAt(),w.cancelled(),w.resultText(),repo.budget(id),repo.attempts(id),repo.verifications(id),repo.agentCalls(id),fixture);
    }
    @Transactional(readOnly=true)
    public WorkflowResponse status(String id,boolean fixture,String owner,boolean admin){
        requireAccess(id,owner,admin);
        return status(id,fixture);
    }
    @Transactional(readOnly=true)
    public void requireAccess(String id,String owner,boolean admin){
        if(!admin&&!repo.ownsWorkflow(id,owner))throw new NoSuchElementException();
        if(repo.findWorkflow(id).isEmpty())throw new NoSuchElementException();
    }
    @Transactional(readOnly=true)
    public void requireBenchmarkAccess(String id,String owner,boolean admin){
        if(!admin&&!repo.ownsBenchmark(id,owner))throw new NoSuchElementException();
        if(repo.batch(id).isEmpty())throw new NoSuchElementException();
    }
    public List<Event> events(String id){repo.findWorkflow(id).orElseThrow(NoSuchElementException::new);return repo.events(id);}
    @Transactional public void cancel(String id){
        repo.findWorkflow(id).orElseThrow(NoSuchElementException::new);
        if(repo.requestCancellation(id)>0)repo.event(id,"CANCEL_REQUEST","No new calls after current attempt");
    }
    @Transactional public void cancel(String id,String owner,boolean admin){
        requireAccess(id,owner,admin);
        cancel(id);
    }
    public List<ModelProfile> profiles(){return repo.profiles();}
    public List<Benchmark> benchmarks(String owner,boolean admin){return repo.benchmarks(owner,admin);}
    public WorkflowRepository.QueueDepth queueDepth(){return repo.queueDepth();}
    public int readinessCheck(){return repo.readinessCheck();}

    private void requireOwner(String id){if(!repo.owns(id,worker))throw new IllegalStateException("Workflow lease lost");}
    @Transactional
    public String enqueue(String key,TaskRequest r,boolean fixture){
        return enqueue(key,r,fixture,"legacy");
    }
    @Transactional
    public String enqueue(String key,TaskRequest r,boolean fixture,String owner){
        repo.lockQueue();
        var existing=existingContract(key,r,owner);
        if(existing.isPresent())return existing.get();
        if(repo.pendingCount()>=8)throw new IllegalStateException("Workflow capacity exceeded");
        String id=UUID.randomUUID().toString();create(id,key,r,fixture,owner);return id;
    }
    public record Claim(String id,TaskRequest request,long deadline,String forcedModel){}
    @Transactional
    public Optional<Claim> claimNext(){
        repo.lockQueue();
        for(String id:repo.expiredClaims()){
            repo.updateTerminal(id,WorkflowStatus.INTERRUPTED,"Worker lease expired; no automatic paid-call replay");
            repo.event(id,"INTERRUPTED","Worker lease expired");
        }
        repo.releaseInterruptedReservations();
        if(repo.activeCount()>0)return Optional.empty();
        var next=repo.nextQueued();
        if(next.isEmpty())return Optional.empty();
        var q=next.get();var task=repo.contract(q.id());
        repo.claim(q.id(),worker);
        repo.event(q.id(),"CLAIMED","Durable queue claimed");
        // Timeout is measured from submission, including time spent waiting in queue.
        return Optional.of(new Claim(q.id(),task,(q.forcedModel()==null?q.createdAt().getTime():System.currentTimeMillis())+task.timeoutMs(),q.forcedModel()));
    }
    @Transactional
    public String createBatch(TaskRequest task,List<String> models,int repetitions,boolean fixture){
        return createBatch(task,models,repetitions,fixture,"legacy");
    }
    @Transactional
    public String createBatch(TaskRequest task,List<String> models,int repetitions,boolean fixture,String owner){
        repo.lockQueue();
        if(repo.pendingCount()+models.size()*repetitions>8)throw new IllegalStateException("Workflow capacity exceeded");
        String batch=UUID.randomUUID().toString();
        repo.insertBenchmarkBatch(batch,owner,task.taskType(),sha256(task.prompt()),task.maxTokens(),task.maxAttempts(),task.timeoutMs(),task.orchestrationMode().name(),fixture);
        for(int round=1;round<=repetitions;round++){
            var order=new ArrayList<>(models);
            if(round%2==0)Collections.reverse(order);
            int position=0;
            for(String model:order){
                String id=UUID.randomUUID().toString();
                create(id,"benchmark-"+id,task,fixture,owner);
                repo.linkBenchmark(id,batch,model,round,position++);
                repo.event(id,"BENCHMARK","Forced model "+model+" round "+round);
            }
        }
        return batch;
    }

    public String createStrategyBatch(TaskRequest baseTask,List<String> fixedModels,boolean fixture,String owner){
        repo.lockQueue();
        // 4 strategies: fixed A, fixed B, adaptive router, adaptive router + bounded recovery
        int total = fixedModels.size() + 2;
        if(repo.pendingCount()+total>8)throw new IllegalStateException("Workflow capacity exceeded");
        String batch=UUID.randomUUID().toString();
        repo.insertBenchmarkBatch(batch,owner,baseTask.taskType(),sha256(baseTask.prompt()),baseTask.maxTokens(),2,baseTask.timeoutMs(),"STRATEGY_COMPARISON",fixture);
        int round=1;
        int position=0;
        // Fixed model baselines (SINGLE_MODEL)
        var fixedTask = new TaskRequest(baseTask.taskType(),baseTask.difficulty(),baseTask.preference(),baseTask.privacyMode(),baseTask.prompt(),baseTask.maxTokens(),1,baseTask.timeoutMs(),com.govmesh.enums.OrchestrationMode.SINGLE_MODEL);
        for(String model:fixedModels){
            String id=UUID.randomUUID().toString();
            create(id,"benchmark-"+id,fixedTask,fixture,owner);
            repo.linkBenchmark(id,batch,model,round,position++);
            repo.event(id,"BENCHMARK","Strategy=fixed-baseline model="+model+" round "+round);
        }
        // Adaptive router baseline
        String adaptiveId=UUID.randomUUID().toString();
        create(adaptiveId,"benchmark-"+adaptiveId,fixedTask,fixture,owner);
        repo.linkBenchmark(adaptiveId,batch,null,round,position++);
        repo.event(adaptiveId,"BENCHMARK","Strategy=adaptive-router baseline round "+round);
        // Adaptive router + bounded recovery
        var recoveryTask = new TaskRequest(baseTask.taskType(),baseTask.difficulty(),baseTask.preference(),baseTask.privacyMode(),baseTask.prompt(),baseTask.maxTokens(),2,baseTask.timeoutMs(),com.govmesh.enums.OrchestrationMode.REVIEW_ON_FAILURE);
        String recoveryId=UUID.randomUUID().toString();
        create(recoveryId,"benchmark-"+recoveryId,recoveryTask,fixture,owner);
        repo.linkBenchmark(recoveryId,batch,null,round,position++);
        repo.event(recoveryId,"BENCHMARK","Strategy=adaptive-router bounded-recovery round "+round);
        return batch;
    }
    public List<WorkflowRepository.BatchRow> batch(String id){var rows=repo.batch(id);if(rows.isEmpty())throw new NoSuchElementException();return rows;}
    public List<Event> eventsAfter(String id,long cursor){return repo.eventsAfter(id,cursor);}

    public java.util.Map<String,Object> benchmarkBatchManifest(String id){return repo.benchmarkBatchManifest(id);}
}
