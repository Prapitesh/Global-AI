package com.govmesh.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Full HTTP lifecycle against the demo profile (fixtures, isolated H2, real scheduler and SSE). */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "spring.datasource.url=jdbc:h2:mem:govmesh-it;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "govmesh.rate-limit.requests-per-minute=2000",
        "govmesh.rate-limit.mutations-per-minute=300"})
@ActiveProfiles("demo")
class WorkflowApiIntegrationTest {
    private static final Set<String> TERMINAL=Set.of("COMPLETED","FAILED","PARTIAL","CANCELLED","INTERRUPTED");
    private static final HttpClient RAW=HttpClient.newHttpClient();

    @LocalServerPort int port;
    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate db;

    private String url(String path){return "http://127.0.0.1:"+port+path;}

    private static String key(){return UUID.randomUUID().toString();}

    private static Map<String,Object> task(String prompt,int maxTokens,int maxAttempts,String privacy){
        return task(prompt,maxTokens,maxAttempts,privacy,"SINGLE_MODEL");
    }

    private static Map<String,Object> task(String prompt,int maxTokens,int maxAttempts,String privacy,String orchestrationMode){
        return Map.of("taskType","JAVA_SECOND_LARGEST","difficulty","EASY","preference","QUALITY","privacyMode",privacy,
                "prompt",prompt,"maxTokens",maxTokens,"maxAttempts",maxAttempts,"timeoutMs",20000,"orchestrationMode",orchestrationMode);
    }

    private static Map<String,Object> comparison(String taskType,List<String> models,int repetitions){
        return Map.of("taskType",taskType,"modelIds",models,"repetitions",repetitions);
    }

    private ResponseEntity<JsonNode> post(String path,String key,Object body){
        var headers=new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if(key!=null)headers.set("Idempotency-Key",key);
        return rest.exchange(url(path),HttpMethod.POST,new HttpEntity<>(body,headers),JsonNode.class);
    }

    private JsonNode get(String path){
        var response=rest.getForEntity(url(path),JsonNode.class);
        assertEquals(200,response.getStatusCode().value(),"GET "+path);
        return response.getBody();
    }

    private String submit(String prompt,int maxTokens,int maxAttempts,String privacy){
        var response=post("/api/workflows",key(),task(prompt,maxTokens,maxAttempts,privacy));
        assertEquals(202,response.getStatusCode().value(),String.valueOf(response.getBody()));
        return response.getBody().path("id").asText();
    }

    @Test
    void dashboardAndStaticAssetsAreServedWithSameOriginCsp(){
        var page=rest.getForEntity(url("/"),String.class);
        assertEquals(200,page.getStatusCode().value());
        assertTrue(page.getBody().contains("/app.js"));
        assertTrue(page.getHeaders().getFirst("Content-Security-Policy").contains("script-src 'self'"));
        var script=rest.getForEntity(url("/app.js"),String.class);
        assertEquals(200,script.getStatusCode().value());
        for(var contract:com.govmesh.enums.TaskContract.values()){
            assertTrue(page.getBody().contains("value=\""+contract.name()+"\""),contract.name()+" missing from dashboard selectors");
            assertTrue(script.getBody().contains(contract.name()),contract.name()+" missing from dashboard prompt map");
        }
        assertEquals(200,rest.getForEntity(url("/styles.css"),String.class).getStatusCode().value());
    }

    @Test
    void evidenceReplayEndpointServesLabeledRealAndSimulatedEvidence(){
        JsonNode summary=get("/api/evidence/real");
        assertEquals("RECORDED_REAL_EVIDENCE_REPLAY",summary.path("evidence_type").asText());
        assertEquals("LOCAL_LIVE_NON_FIXTURE",summary.path("source_mode").asText());
        assertFalse(summary.path("workflow").path("simulated").asBoolean(true));
        assertEquals("COMPLETED",summary.path("workflow").path("status").asText());
        assertEquals(4,summary.path("strategy").path("rows").size());
        assertTrue(summary.path("six_tasks").path("aggregates").size()>0);
        assertTrue(summary.path("simulated_proofs").size()>=2);
        for(JsonNode proof:summary.path("simulated_proofs"))assertTrue(proof.path("simulated").asBoolean());
        JsonNode raw=get("/api/evidence/real/files/real-evidence-workflow.json");
        assertEquals("WORKFLOW_RUN_EVIDENCE",raw.path("evidence_type").asText());
        var missing=rest.getForEntity(url("/api/evidence/real/files/not-listed.json"),JsonNode.class);
        assertEquals(404,missing.getStatusCode().value());
    }

    @Test
    void readinessReportsDatabaseAndBoundedQueueState(){
        var response=rest.getForEntity(url("/api/health/ready"),JsonNode.class);
        assertEquals(200,response.getStatusCode().value());
        assertEquals("READY",response.getBody().path("status").asText());
        assertEquals("UP",response.getBody().path("database").asText());
        assertEquals(8,response.getBody().path("capacity").asInt());
        assertTrue(response.getBody().path("workerEnabled").asBoolean());
    }

    private JsonNode awaitTerminal(String id){
        long deadline=System.currentTimeMillis()+15000;
        JsonNode status=null;
        while(System.currentTimeMillis()<deadline){
            status=get("/api/workflows/"+id);
            if(TERMINAL.contains(status.path("status").asText()))return status;
            sleep(120);
        }
        fail("Workflow "+id+" did not reach a terminal state: "+status);
        return null;
    }

    private JsonNode awaitComparison(String id){
        long deadline=System.currentTimeMillis()+15000;
        JsonNode body=null;
        while(System.currentTimeMillis()<deadline){
            body=get("/api/benchmarks/comparisons/"+id);
            if(body.path("complete").asBoolean())return body;
            sleep(150);
        }
        fail("Comparison "+id+" did not complete: "+body);
        return null;
    }

    private static void sleep(long millis){
        try{Thread.sleep(millis);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
    }

    private static String sha256(String value) throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private HttpResponse<String> raw(HttpMethod method,String path,String accept,String body,String idempotencyKey) throws Exception{
        var builder=HttpRequest.newBuilder(URI.create(url(path))).timeout(Duration.ofSeconds(15));
        if(accept!=null)builder.header("Accept",accept);
        if(idempotencyKey!=null)builder.header("Idempotency-Key",idempotencyKey);
        if(body!=null){
            builder.header("Content-Type","application/json");
            builder.method(method.name(),HttpRequest.BodyPublishers.ofString(body));
        }else builder.method(method.name(),HttpRequest.BodyPublishers.noBody());
        return RAW.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void normalWorkflowCompletesWithVerificationAndArtifactHash() throws Exception{
        String id=submit("Find second largest distinct value",5000,2,"ANY");
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertTrue(done.path("simulated").asBoolean());
        assertEquals("FIXTURE_VALID",done.path("result_text").asText());
        assertEquals(1,done.path("attempts").size());
        assertEquals("SINGLE_MODEL",db.queryForObject("select orchestration_mode from task_contracts where workflow_id=?",String.class,id));
        assertEquals(0,db.queryForObject("select count(*) from workflow_agent_calls where workflow_id=?",Integer.class,id));
        assertEquals(0,done.path("agent_calls").size(),"Unexpected reviewer calls: "+done.path("agent_calls").toPrettyString());
        var attempt=done.path("attempts").get(0);
        assertEquals("PASS",attempt.path("status").asText());
        String candidate=attempt.path("candidate").asText();
        assertEquals("FIXTURE_VALID",candidate);
        assertEquals(sha256(candidate),attempt.path("artifact_sha256").asText());
        assertEquals(64,attempt.path("artifact_sha256").asText().length());
        assertEquals("PASS",done.path("verification").get(0).path("outcome").asText());
        assertEquals(100,done.path("budget").path("consumed").asInt());
        assertEquals(0,done.path("budget").path("reserved").asInt());

        String trace=get("/api/workflows/"+id+"/trace").toString();
        assertTrue(trace.contains("ROUTING"));
        assertTrue(trace.contains("VERIFICATION"));
        assertTrue(trace.contains("COMPLETED"));

        assertEquals(0,db.queryForObject("select count(*) from attempts where artifact_sha256 is null",Integer.class));
        assertEquals(1,db.queryForObject("select count(*) from verification_results v join attempts a on a.id=v.attempt_id where a.workflow_id=?",Integer.class,id));

        // Cancelling an already completed workflow is a no-op that returns 200 and keeps the terminal state.
        var cancel=rest.exchange(url("/api/workflows/"+id+"/cancel"),HttpMethod.POST,HttpEntity.EMPTY,JsonNode.class);
        assertEquals(200,cancel.getStatusCode().value());
        assertEquals("CANCEL_REQUESTED",cancel.getBody().path("status").asText());
        var unchanged=get("/api/workflows/"+id);
        assertEquals("COMPLETED",unchanged.path("status").asText());
        assertFalse(unchanged.path("cancelled").asBoolean());
    }

    @Test
    void failedCandidateRecoversWithSecondAttempt() throws Exception{
        String id=submit("FAULT_FIRST fix the candidate",5000,2,"ANY");
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertEquals(2,done.path("attempts").size());
        assertEquals("FAIL",done.path("attempts").get(0).path("status").asText());
        assertEquals("PASS",done.path("attempts").get(1).path("status").asText());
        assertEquals(2,done.path("verification").size());
        assertEquals("FIXTURE_INVALID",done.path("attempts").get(0).path("candidate").asText());
        assertEquals(sha256("FIXTURE_INVALID"),done.path("attempts").get(0).path("artifact_sha256").asText());
        assertEquals(sha256("FIXTURE_VALID"),done.path("attempts").get(1).path("artifact_sha256").asText());
        assertEquals(200,done.path("budget").path("consumed").asInt());
        assertTrue(get("/api/workflows/"+id+"/trace").toString().contains("RECOVERING"));
    }

    @Test
    void reviewAgentRunsOnlyOnFailedVerificationAndItsUsageIsBudgeted() throws Exception{
        var accepted=post("/api/workflows",key(),task("FAULT_FIRST reviewer-assisted recovery",5000,2,"ANY","REVIEW_ON_FAILURE"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertEquals(2,done.path("attempts").size());
        assertEquals(1,done.path("agent_calls").size());
        JsonNode review=done.path("agent_calls").get(0);
        assertEquals("REVIEWER",review.path("role").asText());
        assertEquals("COMPLETED",review.path("status").asText());
        assertEquals(100,review.path("tokens").asInt());
        assertNotEquals(done.path("attempts").get(0).path("model_id").asText(),review.path("model_id").asText());
        assertEquals(300,done.path("budget").path("consumed").asInt());
        String trace=get("/api/workflows/"+id+"/trace").toString();
        assertTrue(trace.contains("AGENT_REVIEW_STARTED"));
        assertTrue(trace.contains("SIMULATED_REVIEW"));
    }

    @Test
    void plannerAgentRunsBeforeGenerationAndReviewerStillRequiresVerifiedFailure() throws Exception{
        var accepted=post("/api/workflows",key(),task("FAULT_FIRST planner then reviewer",5000,2,"ANY","PLAN_AND_REVIEW"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertEquals(2,done.path("attempts").size());
        assertEquals(2,done.path("agent_calls").size());
        JsonNode planner=null,reviewer=null;
        for(JsonNode call:done.path("agent_calls")){
            if("PLANNER".equals(call.path("role").asText()))planner=call;
            if("REVIEWER".equals(call.path("role").asText()))reviewer=call;
        }
        assertNotNull(planner,"planner call missing");
        assertNotNull(reviewer,"reviewer call missing");
        assertEquals("COMPLETED",planner.path("status").asText());
        assertTrue(planner.path("details").asText().contains("SIMULATED_PLAN"),planner.path("details").asText());
        assertEquals(80,planner.path("tokens").asInt());
        assertEquals(380,done.path("budget").path("consumed").asInt());
        String trace=get("/api/workflows/"+id+"/trace").toString();
        assertTrue(trace.contains("AGENT_PLAN_STARTED"));
        assertTrue(trace.contains("AGENT_PLAN"));
        assertTrue(trace.contains("SIMULATED_PLAN"));
        assertTrue(trace.contains("AGENT_REVIEW"));
    }

    @Test
    void plannerProviderFailureFallsBackToVerifierBackedGeneration() throws Exception{
        var accepted=post("/api/workflows",key(),task("FIXTURE_PLAN_ERROR planner failure fallback",5000,1,"ANY","PLAN_AND_REVIEW"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertEquals(1,done.path("attempts").size());
        assertEquals(1,done.path("agent_calls").size());
        assertEquals("PLANNER",done.path("agent_calls").get(0).path("role").asText());
        assertEquals("PROVIDER_ERROR",done.path("agent_calls").get(0).path("status").asText());
        assertTrue(get("/api/workflows/"+id+"/trace").toString().contains("AGENT_PLAN_ERROR"));
        assertEquals(0,done.path("budget").path("reserved").asInt());
    }

    @Test
    void reviewerIsSkippedWhenNoRecoveryAttemptRemains() throws Exception{
        var accepted=post("/api/workflows",key(),task("FAULT_ALWAYS no retry remains",5000,1,"OFFLINE","REVIEW_ON_FAILURE"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("FAILED",done.path("status").asText());
        assertEquals(1,done.path("attempts").size());
        assertEquals(0,done.path("agent_calls").size());
        assertTrue(get("/api/workflows/"+id+"/trace").toString().contains("Attempt limit reached"));
    }

    @Test
    void reviewerIsSkippedWhenBudgetCannotReserveItsCall() throws Exception{
        var accepted=post("/api/workflows",key(),task("FAULT_FIRST short budget",1450,2,"OFFLINE","REVIEW_ON_FAILURE"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("PARTIAL",done.path("status").asText());
        assertEquals(0,done.path("agent_calls").size());
        String trace=get("/api/workflows/"+id+"/trace").toString();
        assertTrue(trace.contains("Insufficient token budget for reviewer call"),trace);
        assertEquals(0,done.path("budget").path("reserved").asInt());
    }

    @Test
    void reviewerProviderFailureChargesReservationAndFallsBackToVerifierEvidence() throws Exception{
        var accepted=post("/api/workflows",key(),task("FAULT_FIRST FIXTURE_REVIEW_ERROR",5000,2,"ANY","REVIEW_ON_FAILURE"));
        assertEquals(202,accepted.getStatusCode().value());
        String id=accepted.getBody().path("id").asText();
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        assertEquals(2,done.path("attempts").size());
        assertEquals(1,done.path("agent_calls").size());
        assertEquals("PROVIDER_ERROR",done.path("agent_calls").get(0).path("status").asText());
        assertTrue(done.path("agent_calls").get(0).path("tokens").isNull());
        assertEquals(0,done.path("budget").path("reserved").asInt());
        assertTrue(done.path("budget").path("consumed").asInt()>200);
        assertTrue(get("/api/workflows/"+id+"/trace").toString().contains("AGENT_REVIEW_ERROR"));
    }

    @Test
    void insufficientBudgetStopsBeforeProviderCall(){
        String id=submit("tiny",100,1,"ANY");
        JsonNode done=awaitTerminal(id);
        assertEquals("PARTIAL",done.path("status").asText());
        assertEquals("Insufficient token budget before provider call",done.path("result_text").asText());
        assertEquals(0,done.path("attempts").size());
        assertEquals(0,done.path("budget").path("consumed").asInt());
    }

    @Test
    void offlineWorkflowOnlyScoresLocalModels(){
        String id=submit("offline only",5000,1,"OFFLINE");
        JsonNode done=awaitTerminal(id);
        assertEquals("COMPLETED",done.path("status").asText());
        JsonNode events=get("/api/workflows/"+id+"/trace");
        String routing="";
        for(JsonNode event:events)if("ROUTING".equals(event.path("event_type").asText()))routing=event.path("details").asText();
        assertTrue(routing.contains("selected=ollama"),routing);
        assertTrue(routing.contains("openai excluded=offline privacy"),routing);
        assertTrue(routing.contains("gemini excluded=offline privacy"),routing);
        assertFalse(routing.contains("openai="),routing);
        assertFalse(routing.contains("gemini="),routing);
    }

    @Test
    void idempotentReplayReturnsSameWorkflowAndChangedPayloadConflicts(){
        String sharedKey=key();
        var first=post("/api/workflows",sharedKey,task("idempotent payload",5000,1,"ANY"));
        assertEquals(202,first.getStatusCode().value());
        String id=first.getBody().path("id").asText();
        var replay=post("/api/workflows",sharedKey,task("idempotent payload",5000,1,"ANY"));
        assertEquals(202,replay.getStatusCode().value());
        assertEquals(id,replay.getBody().path("id").asText());
        var conflict=post("/api/workflows",sharedKey,task("different payload",5000,1,"ANY"));
        assertEquals(409,conflict.getStatusCode().value());
        assertTrue(conflict.getBody().path("error").isTextual());
        assertEquals("COMPLETED",awaitTerminal(id).path("status").asText());
    }

    @Test
    void activeWorkflowCanBeCancelledDuringProviderCall(){
        String id=submit("FIXTURE_CANCEL slow provider call",5000,2,"ANY");
        long deadline=System.currentTimeMillis()+5000;
        String status="";
        while(System.currentTimeMillis()<deadline){
            status=get("/api/workflows/"+id).path("status").asText();
            if(status.equals("RUNNING"))break;
            if(TERMINAL.contains(status))break;
            sleep(60);
        }
        assertEquals("RUNNING",status,"workflow should be inside the provider call");
        var cancel=rest.exchange(url("/api/workflows/"+id+"/cancel"),HttpMethod.POST,HttpEntity.EMPTY,JsonNode.class);
        assertEquals(200,cancel.getStatusCode().value());
        assertEquals("CANCEL_REQUESTED",cancel.getBody().path("status").asText());
        JsonNode done=awaitTerminal(id);
        assertEquals("CANCELLED",done.path("status").asText());
        assertTrue(done.path("cancelled").asBoolean());
    }

    @Test
    void controlledComparisonRunsBothModelsAndSummarises() throws Exception{
        var created=post("/api/benchmarks/comparisons",null,comparison("JAVA_PALINDROME",List.of("ollama","ollama-coder"),2));
        assertEquals(202,created.getStatusCode().value(),String.valueOf(created.getBody()));
        JsonNode body=awaitComparison(created.getBody().path("id").asText());
        assertTrue(body.path("simulated").asBoolean());
        assertEquals(4,body.path("runs").size());
        assertEquals(2,body.path("summary").size());
        for(JsonNode summary:body.path("summary")){
            assertEquals(2,summary.path("scheduled").asInt());
            assertEquals(2,summary.path("finished").asInt());
            assertEquals(2,summary.path("passed").asInt());
            assertEquals(0,summary.path("failed").asInt());
            assertEquals(0,summary.path("inconclusive").asInt());
            assertTrue(summary.path("averageLatencyMs").isNumber());
            assertTrue(summary.path("averageTokens").isNumber());
        }
        for(JsonNode run:body.path("runs")){
            assertEquals("COMPLETED",run.path("status").asText());
            assertEquals("PASS",run.path("outcome").asText());
        }
    }

    @Test
    void everySupportedContractRunsThroughWorkflowAndBenchmarkApis() throws Exception{
        for(var contract:com.govmesh.enums.TaskContract.values()){
            var request=new java.util.HashMap<>(task("Exercise contract "+contract.name(),5000,1,"OFFLINE"));
            request.put("taskType",contract.name());
            var accepted=post("/api/workflows",key(),request);
            assertEquals(202,accepted.getStatusCode().value(),contract.name());
            String workflowId=accepted.getBody().path("id").asText();
            assertEquals("COMPLETED",awaitTerminal(workflowId).path("status").asText(),contract.name());
            assertEquals(contract.name(),db.queryForObject("select task_type from task_contracts where workflow_id=?",String.class,workflowId));

            var comparison=post("/api/benchmarks/comparisons",null,
                    comparison(contract.name(),List.of("ollama","ollama-coder"),1));
            assertEquals(202,comparison.getStatusCode().value(),contract.name());
            JsonNode result=awaitComparison(comparison.getBody().path("id").asText());
            assertTrue(result.path("complete").asBoolean(),contract.name());
            assertTrue(result.path("simulated").asBoolean(),contract.name());
            assertEquals(2,result.path("runs").size(),contract.name());
            for(JsonNode run:result.path("runs")){
                assertEquals("COMPLETED",run.path("status").asText(),contract.name());
                assertEquals("PASS",run.path("outcome").asText(),contract.name());
            }
        }
    }

    @Test
    void comparisonReportsFinalOutcomeAndTotalGenerationUsageAcrossRecoveryAttempts() throws Exception{
        String batch=UUID.randomUUID().toString();
        String workflow=UUID.randomUUID().toString();
        db.update("insert into workflows(id,idem_key,status,benchmark_batch,forced_model,benchmark_case,benchmark_order) values (?,?,?, ?, ?,1,0)",
                workflow,"benchmark-"+workflow,"COMPLETED",batch,"ollama");
        db.update("insert into task_contracts(workflow_id,task_type,difficulty,preference,privacy_mode,prompt,max_tokens,max_attempts,timeout_ms,orchestration_mode) values (?,?,?,?,?,?,?,?,?,?)",
                workflow,"JAVA_PALINDROME","EASY","QUALITY","OFFLINE","fixture benchmark",10000,2,120000,"REVIEW_ON_FAILURE");
        db.update("insert into attempts(id,workflow_id,attempt_no,model_id,status,latency_ms,used_tokens,candidate,artifact_sha256) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),workflow,1,"ollama","FAIL",10L,100,"first candidate",sha256("first candidate"));
        db.update("insert into attempts(id,workflow_id,attempt_no,model_id,status,latency_ms,used_tokens,candidate,artifact_sha256) values (?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),workflow,2,"ollama","PASS",20L,150,"recovered candidate",sha256("recovered candidate"));
        db.update("insert into workflow_agent_calls(id,workflow_id,role,model_id,status,tokens,latency_ms,details) values (?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),workflow,"REVIEWER","ollama-coder","COMPLETED",35,5L,"fixture review");
        db.update("insert into workflow_agent_calls(id,workflow_id,role,model_id,status,tokens,latency_ms,details) values (?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),workflow,"REVIEWER","ollama-coder","PROVIDER_ERROR",null,2L,"fixture error");

        JsonNode result=get("/api/benchmarks/comparisons/"+batch);
        assertEquals(1,result.path("runs").size());
        JsonNode run=result.path("runs").get(0);
        assertEquals("PASS",run.path("outcome").asText());
        assertEquals(250,run.path("tokens").asInt());
        assertEquals(30,run.path("latencyMs").asLong());
        assertEquals(2,run.path("reviewerCalls").asInt());
        assertTrue(run.path("reviewerTokens").isNull());
        assertEquals(7,run.path("reviewerLatencyMs").asLong());
    }

    @Test
    void eventStreamReplaysHistoryAndClosesAtTerminal() throws Exception{
        String id=submit("stream me",5000,1,"ANY");
        assertEquals("COMPLETED",awaitTerminal(id).path("status").asText());

        var stream=raw(HttpMethod.GET,"/api/workflows/"+id+"/events","text/event-stream",null,null);
        assertEquals(200,stream.statusCode());
        assertTrue(stream.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"));
        assertTrue(stream.body().contains("event:trace"),stream.body());
        assertTrue(stream.body().contains("event:terminal"),stream.body());
        assertTrue(stream.body().contains("COMPLETED"),stream.body());

        // A cursor beyond every stored event must skip history but still deliver the terminal marker.
        var request=HttpRequest.newBuilder(URI.create(url("/api/workflows/"+id+"/events")))
                .header("Accept","text/event-stream").header("Last-Event-ID","999999999").timeout(Duration.ofSeconds(15)).GET().build();
        var after=RAW.send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(200,after.statusCode());
        assertFalse(after.body().contains("event:trace"),after.body());
        assertTrue(after.body().contains("event:terminal"),after.body());
        assertTrue(after.body().contains("COMPLETED"),after.body());
    }

    @Test
    void unknownResourcesReturnJson404EvenForEventStreamClients() throws Exception{
        for(String path:List.of("/api/workflows/not-found","/api/workflows/not-found/trace","/api/benchmarks/comparisons/not-found")){
            var response=rest.getForEntity(url(path),JsonNode.class);
            assertEquals(404,response.getStatusCode().value(),path);
            assertEquals("Resource not found",response.getBody().path("error").asText(),path);
        }
        var cancel=rest.exchange(url("/api/workflows/not-found/cancel"),HttpMethod.POST,HttpEntity.EMPTY,JsonNode.class);
        assertEquals(404,cancel.getStatusCode().value());
        assertEquals("Resource not found",cancel.getBody().path("error").asText());

        var events=raw(HttpMethod.GET,"/api/workflows/not-found/events","text/event-stream",null,null);
        assertEquals(404,events.statusCode(),events.body());
        assertTrue(events.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertTrue(events.body().contains("Resource not found"),events.body());
    }

    @Test
    void invalidRequestsReturnSanitizedJsonErrors() throws Exception{
        var empty=post("/api/workflows",key(),Map.of());
        assertEquals(400,empty.getStatusCode().value());
        assertEquals("Invalid request",empty.getBody().path("error").asText());
        assertTrue(empty.getBody().path("fields").has("taskType"));
        assertTrue(empty.getBody().path("fields").has("prompt"));
        assertTrue(empty.getBody().path("fields").has("maxTokens"));

        var unsupportedType=post("/api/workflows",key(),Map.of("taskType","NOT_A_TASK","difficulty","EASY","preference","QUALITY","privacyMode","OFFLINE","prompt","x","maxTokens",5000,"maxAttempts",1,"timeoutMs",5000));
        assertEquals(400,unsupportedType.getStatusCode().value());
        assertEquals("Unsupported taskType",unsupportedType.getBody().path("error").asText());
        assertFalse(unsupportedType.getBody().toString().contains("TaskContract"));

        Map<String,Object> badDifficulty=new java.util.HashMap<>(task("x",5000,1,"ANY"));
        badDifficulty.put("difficulty","HARD");
        var contract=post("/api/workflows",key(),badDifficulty);
        assertEquals(400,contract.getStatusCode().value());
        assertEquals("Unsupported contract",contract.getBody().path("error").asText());

        var longKey=post("/api/workflows","k".repeat(101),task("x",5000,1,"ANY"));
        assertEquals(400,longKey.getStatusCode().value());
        assertTrue(longKey.getBody().path("error").asText().contains("max 100"));

        var badBenchmarkType=post("/api/benchmarks/comparisons",null,comparison("NOPE",List.of("ollama","ollama-coder"),1));
        assertEquals(400,badBenchmarkType.getStatusCode().value());
        assertEquals("Unsupported taskType",badBenchmarkType.getBody().path("error").asText());

        Map<String,Object> plannerBenchmark=new java.util.HashMap<>(comparison("JAVA_PALINDROME",List.of("ollama","ollama-coder"),1));
        plannerBenchmark.put("orchestrationMode","PLAN_AND_REVIEW");
        var plannerComparison=post("/api/benchmarks/comparisons",null,plannerBenchmark);
        assertEquals(400,plannerComparison.getStatusCode().value(),String.valueOf(plannerComparison.getBody()));
        assertTrue(plannerComparison.getBody().path("error").asText().contains("PLAN_AND_REVIEW"),String.valueOf(plannerComparison.getBody()));

        var cloudBenchmark=post("/api/benchmarks/comparisons",null,comparison("JAVA_PALINDROME",List.of("ollama","openai"),1));
        assertEquals(400,cloudBenchmark.getStatusCode().value());
        assertTrue(cloudBenchmark.getBody().path("error").asText().contains("local"));

        var tooManyRepetitions=post("/api/benchmarks/comparisons",null,comparison("JAVA_PALINDROME",List.of("ollama","ollama-coder"),4));
        assertEquals(400,tooManyRepetitions.getStatusCode().value());
        assertTrue(tooManyRepetitions.getBody().path("fields").has("repetitions"));

        var badAccept=raw(HttpMethod.GET,"/api/models","application/xml",null,null);
        assertEquals(406,badAccept.statusCode());
        assertTrue(badAccept.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertTrue(badAccept.body().contains("Not acceptable"),badAccept.body());

        var badCursorRequest=HttpRequest.newBuilder(URI.create(url("/api/workflows/not-found/events")))
                .header("Accept","text/event-stream").header("Last-Event-ID","abc").timeout(Duration.ofSeconds(15)).GET().build();
        var badCursorResponse=RAW.send(badCursorRequest,HttpResponse.BodyHandlers.ofString());
        assertEquals(400,badCursorResponse.statusCode(),badCursorResponse.body());
        assertTrue(badCursorResponse.headers().firstValue("Content-Type").orElse("").contains("application/json"));
        assertTrue(badCursorResponse.body().contains("Invalid parameter"),badCursorResponse.body());

        var methodNotAllowed=raw(HttpMethod.DELETE,"/api/health",null,null,null);
        assertEquals(405,methodNotAllowed.statusCode());
        assertTrue(methodNotAllowed.body().contains("Method not allowed"),methodNotAllowed.body());
    }
}
