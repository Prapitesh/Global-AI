package com.govmesh.repository;

import com.govmesh.dto.TaskRequest;
import com.govmesh.model.WorkflowData.*;
import com.govmesh.enums.WorkflowStatus;
import com.govmesh.enums.AttemptStatus;
import com.govmesh.enums.VerificationOutcome;
import com.govmesh.enums.OrchestrationMode;
import com.govmesh.provider.ModelGateway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import java.util.*;

/** SQL operations only. Business transactions are coordinated by WorkflowPersistenceService. */
@Repository
public class WorkflowRepository {
    private final JdbcTemplate db;
    public WorkflowRepository(JdbcTemplate db) { this.db=db; }

    private static final RowMapper<ModelProfile> PROFILE=(r,n)->new ModelProfile(r.getString("model_id"),r.getString("difficulty"),r.getInt("samples"),r.getInt("passed"),r.getInt("completed"),r.getInt("calls"),r.getLong("latency_ms"));
    private static final RowMapper<WorkflowRow> WORKFLOW=(r,n)->new WorkflowRow(r.getString("id"),r.getString("idem_key"),WorkflowStatus.valueOf(r.getString("status")),r.getTimestamp("created_at"),r.getBoolean("cancelled"),r.getString("result_text"));
    private static final RowMapper<Budget> BUDGET=(r,n)->new Budget(r.getString("workflow_id"),r.getInt("max_tokens"),r.getInt("reserved"),r.getInt("consumed"));
    private static final RowMapper<Attempt> ATTEMPT=(r,n)->new Attempt(r.getString("id"),r.getString("workflow_id"),r.getInt("attempt_no"),r.getString("model_id"),AttemptStatus.valueOf(r.getString("status")),r.getObject("latency_ms",Long.class),r.getObject("used_tokens",Integer.class),r.getObject("input_tokens",Integer.class),r.getObject("output_tokens",Integer.class),r.getBigDecimal("estimated_cost_usd"),r.getObject("pricing_as_of",java.time.LocalDate.class),r.getString("candidate"),r.getString("artifact_sha256"));
    private static final RowMapper<Verification> VERIFICATION=(r,n)->new Verification(r.getString("id"),r.getString("attempt_id"),VerificationOutcome.valueOf(r.getString("outcome")),r.getString("evidence"),r.getTimestamp("created_at"));
    private static final RowMapper<AgentCall> AGENT_CALL=(r,n)->new AgentCall(r.getString("id"),r.getString("workflow_id"),r.getString("role"),r.getString("model_id"),r.getString("status"),r.getObject("tokens",Integer.class),r.getObject("input_tokens",Integer.class),r.getObject("output_tokens",Integer.class),r.getBigDecimal("estimated_cost_usd"),r.getObject("pricing_as_of",java.time.LocalDate.class),r.getObject("latency_ms",Long.class),r.getString("details"),r.getTimestamp("created_at"));
    private static final RowMapper<Event> EVENT=(r,n)->new Event(r.getLong("id"),r.getString("workflow_id"),r.getString("event_type"),r.getString("details"),r.getTimestamp("created_at"));
    private static final RowMapper<Benchmark> BENCHMARK=(r,n)->new Benchmark(r.getString("id"),r.getString("model_id"),r.getString("task_type"),r.getString("outcome"),r.getObject("latency_ms",Long.class),r.getObject("tokens",Integer.class),r.getObject("input_tokens",Integer.class),r.getObject("output_tokens",Integer.class),r.getBigDecimal("estimated_cost_usd"),r.getObject("pricing_as_of",java.time.LocalDate.class),r.getTimestamp("created_at"));

    public Optional<String> modelName(String id){return db.queryForList("select model_name from model_registry where id=?",String.class,id).stream().findFirst();}
    public String ownerId(String id){return db.queryForObject("select owner_id from workflows where id=?",String.class,id);}
    public void insertModel(String id,String provider,String name,boolean local){db.update("insert into model_registry(id,provider,model_name,local_model) values (?,?,?,?)",id,provider,name,local);}
    public void deleteProfiles(String id){db.update("delete from model_profiles where model_id=?",id);}
    public void updateModelName(String id,String name){db.update("update model_registry set model_name=? where id=?",name,id);}
    public boolean profileExists(String id,String difficulty){return db.queryForObject("select count(*) from model_profiles where model_id=? and difficulty=?",Integer.class,id,difficulty)>0;}
    public void insertProfile(String id,String difficulty){db.update("insert into model_profiles(model_id,difficulty) values (?,?)",id,difficulty);}
    
    public void releaseInterruptedReservations(){db.update("update budget_ledger set consumed=consumed+reserved,reserved=0 where workflow_id in (select id from workflows where status='INTERRUPTED') and reserved>0");}
    public List<ModelProfile> profiles(){return db.query("select * from model_profiles order by model_id,difficulty",PROFILE);}
    public List<Benchmark> benchmarks(String owner,boolean admin){return db.query("select b.* from benchmark_runs b left join workflows w on w.id=b.workflow_id where ?=true or w.owner_id=? order by b.created_at desc",BENCHMARK,admin,owner);}
    public ModelProfile profile(String model,String difficulty){return db.queryForObject("select * from model_profiles where model_id=? and difficulty=?",PROFILE,model,difficulty);}
    public List<String> findByIdempotencyKey(String key){return db.queryForList("select id from workflows where idem_key=?",String.class,key);}
    public TaskRequest contract(String id){return db.queryForObject("select * from task_contracts where workflow_id=?",(r,n)->new TaskRequest(r.getString("task_type"),r.getString("difficulty"),r.getString("preference"),r.getString("privacy_mode"),r.getString("prompt"),r.getInt("max_tokens"),r.getInt("max_attempts"),r.getInt("timeout_ms"),OrchestrationMode.valueOf(r.getString("orchestration_mode"))),id);}
    public void insertWorkflow(String id,String key,String owner){db.update("insert into workflows(id,idem_key,status,owner_id) values (?,?,?,?)",id,key,WorkflowStatus.RECEIVED.name(),owner);}
    public boolean ownsWorkflow(String id,String owner){return db.queryForObject("select count(*) from workflows where id=? and owner_id=?",Integer.class,id,owner)>0;}
    public boolean ownsBenchmark(String id,String owner){return db.queryForObject("select count(*) from workflows where benchmark_batch=? and owner_id=?",Integer.class,id,owner)>0;}
    public void insertContract(String id,TaskRequest r){db.update("insert into task_contracts(workflow_id,task_type,difficulty,preference,privacy_mode,prompt,max_tokens,max_attempts,timeout_ms,orchestration_mode) values (?,?,?,?,?,?,?,?,?,?)",id,r.taskType(),r.difficulty(),r.preference(),r.privacyMode(),r.prompt(),r.maxTokens(),r.maxAttempts(),r.timeoutMs(),r.orchestrationMode().name());}
    public void insertBudget(String id,int max){db.update("insert into budget_ledger(workflow_id,max_tokens) values (?,?)",id,max);}
    public void event(String id,String type,String details){db.update("insert into execution_events(workflow_id,event_type,details) values (?,?,?)",id,type,details);}
    public void updateStatus(String id,WorkflowStatus status){db.update("update workflows set status=? where id=?",status.name(),id);}
    public void updateTerminal(String id,WorkflowStatus status,String result){db.update("update workflows set status=?,result_text=? where id=?",status.name(),result,id);}
    public boolean cancelled(String id){return Boolean.TRUE.equals(db.queryForObject("select cancelled from workflows where id=?",Boolean.class,id));}
    public Optional<WorkflowRow> findWorkflow(String id){return db.query("select * from workflows where id=?",WORKFLOW,id).stream().findFirst();}
    public Budget budget(String id){return db.queryForObject("select * from budget_ledger where workflow_id=?",BUDGET,id);}
    public List<Attempt> attempts(String id){return db.query("select * from attempts where workflow_id=? order by attempt_no",ATTEMPT,id);}
    public List<Verification> verifications(String id){return db.query("select v.* from verification_results v join attempts a on a.id=v.attempt_id where a.workflow_id=? order by a.attempt_no,v.created_at,v.id",VERIFICATION,id);}
    public List<AgentCall> agentCalls(String id){return db.query("select * from workflow_agent_calls where workflow_id=? order by created_at,id",AGENT_CALL,id);}
    public List<Event> events(String id){return db.query("select * from execution_events where workflow_id=? order by id",EVENT,id);}
    public int requestCancellation(String id){return db.update("update workflows set cancelled=true where id=? and status in ('RECEIVED','ROUTED','RUNNING','VERIFYING','RECOVERING')",id);}
    public void reserve(String id,int value){db.update("update budget_ledger set reserved=? where workflow_id=?",value,id);}
    public void reconcile(String id,int used){db.update("update budget_ledger set reserved=0,consumed=? where workflow_id=?",used,id);}
    public void startAttempt(String aid,String id,int number,String model){db.update("insert into attempts(id,workflow_id,attempt_no,model_id,status) values (?,?,?,?,?)",aid,id,number,model,AttemptStatus.RUNNING.name());}
    public void attemptStatus(String id,AttemptStatus state){db.update("update attempts set status=? where id=?",state.name(),id);}
    public void providerFailure(String model,String diff){db.update("update model_profiles set calls=calls+1 where model_id=? and difficulty=?",model,diff);}
    public void candidate(String aid,long latency,Integer tokens,Integer inputTokens,Integer outputTokens,java.math.BigDecimal cost,java.time.LocalDate pricingAsOf,String code,String sha256){db.update("update attempts set status='VERIFYING',latency_ms=?,used_tokens=?,input_tokens=?,output_tokens=?,estimated_cost_usd=?,pricing_as_of=?,candidate=?,artifact_sha256=? where id=?",latency,tokens,inputTokens,outputTokens,cost,pricingAsOf,code,sha256,aid);}
    public void providerSuccess(String model,String diff,long latency){db.update("update model_profiles set calls=calls+1,completed=completed+1,latency_ms=latency_ms+? where model_id=? and difficulty=?",latency,model,diff);}
    public void insertVerification(String id,String aid,VerificationOutcome outcome,String evidence){db.update("insert into verification_results(id,attempt_id,outcome,evidence) values (?,?,?,?)",id,aid,outcome.name(),evidence);}
    public void startAgentCall(String callId,String workflowId,String role,String modelId,String details){db.update("insert into workflow_agent_calls(id,workflow_id,role,model_id,status,details) values (?,?,?,?,?,?)",callId,workflowId,role,modelId,"RUNNING",details);}
    public void finishAgentCall(String callId,String status,Integer tokens,Integer inputTokens,Integer outputTokens,java.math.BigDecimal cost,java.time.LocalDate pricingAsOf,Long latencyMs,String details){db.update("update workflow_agent_calls set status=?,tokens=?,input_tokens=?,output_tokens=?,estimated_cost_usd=?,pricing_as_of=?,latency_ms=?,details=? where id=?",status,tokens,inputTokens,outputTokens,cost,pricingAsOf,latencyMs,details,callId);}
    public void recordQuality(String model,String diff,boolean passed){db.update("update model_profiles set samples=samples+1,passed=passed+? where model_id=? and difficulty=?",passed?1:0,model,diff);}
    public void recordBenchmark(String id,String workflowId,String model,String task,String outcome,ModelGateway.Reply reply){db.update("insert into benchmark_runs(id,model_id,task_type,outcome,latency_ms,tokens,input_tokens,output_tokens,estimated_cost_usd,pricing_as_of,workflow_id) values (?,?,?,?,?,?,?,?,?,?,?)",id,model,task,outcome,reply==null?null:reply.latencyMs(),reply==null?null:reply.tokens(),reply==null?null:reply.inputTokens(),reply==null?null:reply.outputTokens(),reply==null?null:reply.estimatedCostUsd(),reply==null?null:reply.pricingAsOf(),workflowId);}

    public record Queued(String id,java.sql.Timestamp createdAt,String forcedModel,String workerId){}
    public void lockQueue(){db.queryForObject("select id from execution_mutex where id=1 for update",Integer.class);}
    public int pendingCount(){return db.queryForObject("select count(*) from workflows where status in ('RECEIVED','RUNNING','ROUTED','VERIFYING','RECOVERING')",Integer.class);}
    public int activeCount(){return db.queryForObject("select count(*) from workflows where worker_id is not null and status in ('RECEIVED','RUNNING','ROUTED','VERIFYING','RECOVERING')",Integer.class);}
    public record QueueDepth(int pending,int active,int capacity){}
    public QueueDepth queueDepth(){return new QueueDepth(pendingCount(),activeCount(),8);}
    public int readinessCheck(){return db.queryForObject("select 1",Integer.class);}
    public List<String> expiredClaims(){return db.queryForList("select id from workflows where worker_id is not null and lease_until < CURRENT_TIMESTAMP and status in ('RECEIVED','RUNNING','ROUTED','VERIFYING','RECOVERING') for update",String.class);}
    public Optional<Queued> nextQueued(){return db.query("select id,created_at,forced_model,worker_id from workflows where status='RECEIVED' and worker_id is null order by created_at,benchmark_case,benchmark_order,id limit 1",(r,n)->new Queued(r.getString(1),r.getTimestamp(2),r.getString(3),r.getString(4))).stream().findFirst();}
    public void claim(String id,String worker){db.update("update workflows set worker_id=?,lease_until=? where id=?",worker,new java.sql.Timestamp(System.currentTimeMillis()+300000),id);}
    public boolean owns(String id,String worker){
        return !db.queryForList("select id from workflows where id=? and worker_id=? and lease_until>CURRENT_TIMESTAMP and status in ('RECEIVED','RUNNING','ROUTED','VERIFYING','RECOVERING') for update",String.class,id,worker).isEmpty();
    }
    public void linkBenchmark(String id,String batch,String model,int round,int order){db.update("update workflows set benchmark_batch=?,forced_model=?,benchmark_case=?,benchmark_order=? where id=?",batch,model,round,order,id);}

    public void insertBenchmarkBatch(String id,String owner,String taskType,String promptSha256,int maxTokens,int maxAttempts,int timeoutMs,String mode,boolean fixture){
        try {
            db.update("insert into benchmark_batches(id,owner_id,task_type,prompt_sha256,max_tokens,max_attempts,timeout_ms,orchestration_mode,fixture) values(?,?,?,?,?,?,?,?,?)",
                    id,owner,taskType,promptSha256,maxTokens,maxAttempts,timeoutMs,mode,fixture);
        } catch (Exception ignored) {
            // backward compatibility if migration/table not present in unusual contexts
        }
    }

    public java.util.Map<String,Object> benchmarkBatchManifest(String id){
        try {
            return db.queryForMap("select id,owner_id,task_type,prompt_sha256,max_tokens,max_attempts,timeout_ms,orchestration_mode,fixture,created_at from benchmark_batches where id=?", id);
        } catch (Exception e) {
            return java.util.Collections.emptyMap();
        }
    }
    public record BatchRow(String workflowId,String modelId,int round,String status,Integer tokens,Long latencyMs,String outcome,
                           Integer inputTokens,Integer outputTokens,java.math.BigDecimal estimatedCostUsd,java.time.LocalDate pricingAsOf,
                           int reviewerCalls,Integer reviewerTokens,Integer reviewerInputTokens,Integer reviewerOutputTokens,
                           java.math.BigDecimal reviewerEstimatedCostUsd,java.time.LocalDate reviewerPricingAsOf,
                           Long reviewerLatencyMs,String orchestrationMode,String initialOutcome){
        public BatchRow(String workflowId,String modelId,int round,String status,Integer tokens,Long latencyMs,String outcome){
            this(workflowId,modelId,round,status,tokens,latencyMs,outcome,null,null,null,null,
                    0,null,null,null,null,null,null,OrchestrationMode.SINGLE_MODEL.name(),null);
        }
        public BatchRow(String workflowId,String modelId,int round,String status,Integer tokens,Long latencyMs,String outcome,
                        int reviewerCalls,Integer reviewerTokens,Long reviewerLatencyMs,String orchestrationMode){
            this(workflowId,modelId,round,status,tokens,latencyMs,outcome,null,null,null,null,reviewerCalls,
                    reviewerTokens,null,null,null,null,reviewerLatencyMs,orchestrationMode,null);
        }
    }
    public List<BatchRow> batch(String batch){
        String sql="select w.id,w.forced_model,w.benchmark_case,w.status,g.total_tokens,g.total_latency,a.status as outcome,"
                +"g.input_tokens,g.output_tokens,g.estimated_cost_usd,g.pricing_as_of,"
                +"coalesce((select count(*) from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER'),0) as reviewer_calls,"
                +"(select case when count(*)=count(tokens) then cast(sum(tokens) as integer) end from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_tokens,"
                +"(select case when count(*)=count(input_tokens) then cast(sum(input_tokens) as integer) end from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_input_tokens,"
                +"(select case when count(*)=count(output_tokens) then cast(sum(output_tokens) as integer) end from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_output_tokens,"
                +"(select case when count(*)=count(estimated_cost_usd) then sum(estimated_cost_usd) end from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_cost,"
                +"(select max(pricing_as_of) from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_pricing_as_of,"
                +"(select case when count(*)=count(latency_ms) then cast(sum(latency_ms) as bigint) end from workflow_agent_calls ac where ac.workflow_id=w.id and ac.role='REVIEWER') as reviewer_latency_ms,"
                +"tc.orchestration_mode,first_attempt.status as initial_outcome from workflows w join task_contracts tc on tc.workflow_id=w.id "
                +"left join (select workflow_id,case when count(*)=count(used_tokens) then cast(sum(used_tokens) as integer) end as total_tokens,"
                +"case when count(*)=count(latency_ms) then cast(sum(latency_ms) as bigint) end as total_latency,"
                +"case when count(*)=count(input_tokens) then cast(sum(input_tokens) as integer) end as input_tokens,"
                +"case when count(*)=count(output_tokens) then cast(sum(output_tokens) as integer) end as output_tokens,"
                +"case when count(*)=count(estimated_cost_usd) then sum(estimated_cost_usd) end as estimated_cost_usd,"
                +"max(pricing_as_of) as pricing_as_of from attempts group by workflow_id) g on g.workflow_id=w.id "
                +"left join attempts a on a.workflow_id=w.id and a.attempt_no=(select max(a2.attempt_no) from attempts a2 where a2.workflow_id=w.id) "
                +"left join attempts first_attempt on first_attempt.workflow_id=w.id and first_attempt.attempt_no=1 "
                +"where w.benchmark_batch=? order by w.benchmark_case,w.forced_model";
        return db.query(sql,(r,n)->new BatchRow(r.getString(1),r.getString(2)==null?"adaptive-router":r.getString(2),r.getInt(3),r.getString(4),
                r.getObject(5,Integer.class),r.getObject(6,Long.class),r.getString(7),r.getObject(8,Integer.class),
                r.getObject(9,Integer.class),r.getBigDecimal(10),r.getObject(11,java.time.LocalDate.class),r.getInt(12),
                r.getObject(13,Integer.class),r.getObject(14,Integer.class),r.getObject(15,Integer.class),
                r.getBigDecimal(16),r.getObject(17,java.time.LocalDate.class),r.getObject(18,Long.class),
                r.getString(19),r.getString(20)),batch);
    }
    public List<Event> eventsAfter(String id,long cursor){return db.query("select * from execution_events where workflow_id=? and id>? order by id limit 100",EVENT,id,cursor);}
}
