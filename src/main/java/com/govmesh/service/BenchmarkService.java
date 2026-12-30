package com.govmesh.service;
import com.govmesh.dto.*;
import com.govmesh.provider.ModelGateway;
import com.govmesh.repository.WorkflowRepository.BatchRow;
import com.govmesh.enums.TaskContract;
import com.govmesh.enums.OrchestrationMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.util.*;
@Service
public class BenchmarkService {
    private final WorkflowPersistenceService persistence;
    private final ModelGateway gateway;
    private final boolean fixture;
    private static final Set<String> TERMINAL=Set.of("COMPLETED","FAILED","PARTIAL","CANCELLED","INTERRUPTED");
    public BenchmarkService(WorkflowPersistenceService persistence,ModelGateway gateway,@Value("${govmesh.fixture}") boolean fixture){this.persistence=persistence;this.gateway=gateway;this.fixture=fixture;}
    public String submit(BenchmarkRequest request){
        return submit(request,"legacy");
    }
    public String submit(BenchmarkRequest request,String owner){
        if(request.orchestrationMode()==OrchestrationMode.PLAN_AND_REVIEW)throw new IllegalArgumentException("PLAN_AND_REVIEW is for single workflows; benchmarks support SINGLE_MODEL and REVIEW_ON_FAILURE");
        var task=TaskContract.require(request.taskType());
        var eligible=gateway.models().stream().filter(m->m.local()&&m.enabled()).map(ModelGateway.Model::id).toList();
        if(new HashSet<>(request.modelIds()).size()!=2||!eligible.containsAll(request.modelIds()))throw new IllegalArgumentException("Choose two distinct enabled local models");
        int maxAttempts=request.orchestrationMode()==OrchestrationMode.REVIEW_ON_FAILURE?2:1;
        var contract=new TaskRequest(task.name(),"EASY","QUALITY","OFFLINE",task.benchmarkPrompt(),10000,maxAttempts,120000,request.orchestrationMode());
        return persistence.createBatch(contract,request.modelIds(),request.repetitions(),fixture,owner);
    }
    public String submitStrategy(BenchmarkRequest request,String owner){
        var task=TaskContract.require(request.taskType());
        var eligible=gateway.models().stream().filter(m->m.local()&&m.enabled()).map(ModelGateway.Model::id).toList();
        if(new HashSet<>(request.modelIds()).size()!=2||!eligible.containsAll(request.modelIds()))throw new IllegalArgumentException("Choose two distinct enabled local models");
        var contract=new TaskRequest(task.name(),"EASY","QUALITY","OFFLINE",task.benchmarkPrompt(),10000,2,120000,com.govmesh.enums.OrchestrationMode.SINGLE_MODEL);
        return persistence.createStrategyBatch(contract,request.modelIds(),fixture,owner);
    }

    public BenchmarkComparison get(String id){
        return get(id,"legacy",true);
    }
    public BenchmarkComparison get(String id,String owner,boolean admin){
        persistence.requireBenchmarkAccess(id,owner,admin);
        var rows=persistence.batch(id);
        var summaries=new ArrayList<BenchmarkComparison.Summary>();
        var groups = new java.util.LinkedHashMap<String, java.util.List<com.govmesh.repository.WorkflowRepository.BatchRow>>();
        for (var r : rows) {
            String key = (r.modelId() == null ? "adaptive-router" : r.modelId()) + "|" + (r.orchestrationMode() == null ? "" : r.orchestrationMode());
            groups.computeIfAbsent(key, k -> new java.util.ArrayList<>()).add(r);
        }
        for (var entry : groups.entrySet()) {
            var group = entry.getValue();
            String model = group.get(0).modelId() == null ? "adaptive-router" : group.get(0).modelId();
            String mode = group.get(0).orchestrationMode();
            if ("adaptive-router".equals(model) && mode != null) model = "adaptive-router (" + mode.toLowerCase().replace('_','-') + ")";
            var finished=group.stream().filter(r->TERMINAL.contains(r.status())).toList();
            int pass=(int)finished.stream().filter(r->"COMPLETED".equals(r.status())&&"PASS".equals(r.outcome())).count();
            int fail=(int)finished.stream().filter(r->"FAIL".equals(r.outcome())).count();
            var latencies=finished.stream().filter(r->r.latencyMs()!=null).map(r->r.latencyMs()).sorted().toList();
            Double avgLatency=latencies.isEmpty()?null:latencies.stream().mapToLong(Long::longValue).average().orElse(Double.NaN);
            Double medianLatency=latencies.isEmpty()?null:median(latencies);
            var tokens=finished.stream().filter(r->r.tokens()!=null).mapToInt(r->r.tokens()).average();
            int reviewerCalls=group.stream().mapToInt(r->r.reviewerCalls()).sum();
            var reviewerRuns=group.stream().filter(r->r.reviewerCalls()>0).toList();
            Integer reviewerTokens=reviewerRuns.isEmpty()||reviewerRuns.stream().anyMatch(r->r.reviewerTokens()==null)?null:
                    reviewerRuns.stream().map(BatchRow::reviewerTokens).reduce(Integer::sum).orElse(null);
            Long reviewerLatency=reviewerRuns.isEmpty()||reviewerRuns.stream().anyMatch(r->r.reviewerLatencyMs()==null)?null:
                    reviewerRuns.stream().map(BatchRow::reviewerLatencyMs).reduce(Long::sum).orElse(null);
            Integer inputTokens=finished.isEmpty()||finished.stream().anyMatch(r->r.inputTokens()==null)?null:
                    finished.stream().map(BatchRow::inputTokens).reduce(Integer::sum).orElse(null);
            Integer outputTokens=finished.isEmpty()||finished.stream().anyMatch(r->r.outputTokens()==null)?null:
                    finished.stream().map(BatchRow::outputTokens).reduce(Integer::sum).orElse(null);
            var cost=finished.isEmpty()||finished.stream().anyMatch(r->r.estimatedCostUsd()==null)?null:
                    finished.stream().map(BatchRow::estimatedCostUsd).reduce(java.math.BigDecimal::add).orElse(null);
            var pricingDates=finished.stream().map(BatchRow::pricingAsOf).filter(Objects::nonNull).distinct().toList();
            var pricingAsOf=pricingDates.size()==1?pricingDates.getFirst():null;
            Integer reviewerInputTokens=reviewerRuns.isEmpty()||reviewerRuns.stream().anyMatch(r->r.reviewerInputTokens()==null)?null:
                    reviewerRuns.stream().map(BatchRow::reviewerInputTokens).reduce(Integer::sum).orElse(null);
            Integer reviewerOutputTokens=reviewerRuns.isEmpty()||reviewerRuns.stream().anyMatch(r->r.reviewerOutputTokens()==null)?null:
                    reviewerRuns.stream().map(BatchRow::reviewerOutputTokens).reduce(Integer::sum).orElse(null);
            var reviewerCost=reviewerRuns.isEmpty()||reviewerRuns.stream().anyMatch(r->r.reviewerEstimatedCostUsd()==null)?null:
                    reviewerRuns.stream().map(BatchRow::reviewerEstimatedCostUsd).reduce(java.math.BigDecimal::add).orElse(null);
            int firstAttemptPasses=(int)group.stream().filter(r->"PASS".equals(r.initialOutcome())).count();
            int finalPasses=(int)group.stream().filter(r->"COMPLETED".equals(r.status())&&"PASS".equals(r.outcome())).count();
            int reviewerAssistedRuns=(int)group.stream().filter(r->r.reviewerCalls()>0&&"FAIL".equals(r.initialOutcome())).count();
            int reviewerAssistedPasses=(int)group.stream().filter(r->r.reviewerCalls()>0&&"FAIL".equals(r.initialOutcome())
                    &&"COMPLETED".equals(r.status())&&"PASS".equals(r.outcome())).count();
            int reviewerAssistedFailures=(int)group.stream().filter(r->r.reviewerCalls()>0&&"FAIL".equals(r.initialOutcome())
                    &&"FAIL".equals(r.outcome())).count();
            int reviewerAssistedInconclusive=reviewerAssistedRuns-reviewerAssistedPasses-reviewerAssistedFailures;
            summaries.add(new BenchmarkComparison.Summary(model,group.size(),finished.size(),pass,fail,finished.size()-pass-fail,
                    avgLatency,medianLatency,tokens.isPresent()?tokens.getAsDouble():null,
                    firstAttemptPasses,finalPasses,
                    reviewerCalls,reviewerTokens,reviewerLatency,inputTokens,outputTokens,cost,pricingAsOf,
                    reviewerInputTokens,reviewerOutputTokens,reviewerCost,
                    reviewerAssistedRuns,reviewerAssistedPasses,reviewerAssistedFailures,reviewerAssistedInconclusive));
        }
        List<String> modelIds=rows.stream().map(BatchRow::modelId).distinct().sorted().toList();
        int repetitions=rows.stream().mapToInt(BatchRow::round).max().orElse(0);
        String modeHint = rows.stream().anyMatch(r->r.reviewerCalls()>0) ? "REVIEW_ON_FAILURE(observed)" : "SINGLE_MODEL_OR_NO_REVIEW_OBSERVED";
        var stored = persistence.benchmarkBatchManifest(id);
        String taskType = stored.get("task_type")==null?null:String.valueOf(stored.get("task_type"));
        String mode = stored.get("orchestration_mode")==null?modeHint:String.valueOf(stored.get("orchestration_mode"));
        Integer maxTokens = stored.get("max_tokens")==null?10000:((Number)stored.get("max_tokens")).intValue();
        Integer maxAttempts = stored.get("max_attempts")==null?null:((Number)stored.get("max_attempts")).intValue();
        Integer timeoutMs = stored.get("timeout_ms")==null?120000:((Number)stored.get("timeout_ms")).intValue();
        String promptSha = stored.get("prompt_sha256")==null?null:String.valueOf(stored.get("prompt_sha256"));
        String createdAt = stored.get("created_at")==null?null:String.valueOf(stored.get("created_at"));
        String note = "Manifest includes stored batch config" + (promptSha==null?"":" (prompt_sha256="+promptSha+")") + (createdAt==null?"":", created_at="+createdAt) + ". Model versions/runtime image tags are environment-specific; see diagnostics.";
        var manifest=new BenchmarkComparison.Manifest(taskType, modelIds, repetitions, mode, null, promptSha, maxTokens, maxAttempts, timeoutMs, fixture, createdAt, note);
        return new BenchmarkComparison(id,fixture,rows.stream().allMatch(r->TERMINAL.contains(r.status())),manifest,rows,summaries);
    }

    private static double median(List<Long> sorted){
        int n=sorted.size();
        if(n%2==1) return sorted.get(n/2).doubleValue();
        return (sorted.get(n/2 - 1) + sorted.get(n/2)) / 2.0;
    }
}
