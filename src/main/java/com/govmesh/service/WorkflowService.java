package com.govmesh.service;
import com.govmesh.dto.*;
import com.govmesh.enums.TaskContract;
import com.govmesh.enums.WorkflowStatus;
import com.govmesh.model.WorkflowData.*;
import com.govmesh.provider.ModelGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import jakarta.annotation.PostConstruct;
import java.util.*;
@Service
public class WorkflowService {
    private static final Logger log=LoggerFactory.getLogger(WorkflowService.class);
    private final WorkflowPersistenceService persistence;
    private final WorkflowExecutionService execution;
    private final ModelGateway gateway;
    private final boolean fixture;
    @Value("${govmesh.worker-enabled:true}") boolean workerEnabled;
    public WorkflowService(WorkflowPersistenceService persistence,WorkflowExecutionService execution,ModelGateway gateway,@Value("${govmesh.fixture}") boolean fixture){
        this.persistence=persistence;this.execution=execution;this.gateway=gateway;this.fixture=fixture;
    }
    @PostConstruct void init(){persistence.initialize(gateway.models());}
    // One active workflow across the database. External calls are outside transactions.
    @Scheduled(fixedDelay=250)
    public void work(){
        if(!workerEnabled)return;
        var claim=persistence.claimNext();
        if(claim.isEmpty())return;
        var c=claim.get();
        try{execution.execute(c.id(),c.request(),c.deadline(),c.forcedModel());}
        catch(Exception e){
            log.error("Workflow {} failed ({})",c.id(),e.getClass().getSimpleName());
            try{persistence.terminal(c.id(),WorkflowStatus.FAILED,"Internal execution error");}catch(Exception lost){log.warn("Unable to finalize workflow {}; lease lost or DB unavailable",c.id());}
        }
    }
    public List<ModelGateway.Model> models(){return gateway.models();}
    public List<ModelProfile> profiles(){return persistence.profiles();}
    public List<Benchmark> benchmarks(String owner,boolean admin){return persistence.benchmarks(owner,admin);}
    public WorkflowPersistenceService.Readiness readiness(){return new WorkflowPersistenceService.Readiness(persistence.readinessCheck(),persistence.queueDepth(),workerEnabled);}
    public WorkflowResponse status(String id){return persistence.status(id,fixture);}
    public WorkflowResponse status(String id,String owner,boolean admin){return persistence.status(id,fixture,owner,admin);}
    public List<Event> events(String id){return persistence.events(id);}
    public void cancel(String id){persistence.cancel(id);}
    public void cancel(String id,String owner,boolean admin){persistence.cancel(id,owner,admin);}
    public String submit(TaskRequest r,String key){
        return submit(r,key,"legacy");
    }
    public String submit(TaskRequest r,String key,String owner){
        validate(r,key);
        return persistence.enqueue(key,r,fixture,owner);
    }
    private void validate(TaskRequest r,String key){
        if(!List.of("EASY","MEDIUM").contains(r.difficulty())||!List.of("QUALITY","SPEED","ECONOMY").contains(r.preference())
           ||!List.of("OFFLINE","ANY").contains(r.privacyMode()))throw new IllegalArgumentException("Unsupported contract");
        TaskContract.require(r.taskType());
        if(key==null||key.isBlank()||key.length()>100)throw new IllegalArgumentException("Idempotency-Key required (max 100 chars)");
    }
}
