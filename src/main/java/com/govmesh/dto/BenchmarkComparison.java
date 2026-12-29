package com.govmesh.dto;
import com.govmesh.repository.WorkflowRepository.BatchRow;
import java.util.List;
public record BenchmarkComparison(String id,boolean simulated,boolean complete,Manifest manifest,List<BatchRow> runs,List<Summary> summary){
    public record Manifest(String taskType,List<String> modelIds,int repetitions,String orchestrationMode,
                           String prompt,String promptSha256,Integer maxTokens,Integer maxAttempts,Integer timeoutMs,boolean fixture,
                           String createdAt,String evidenceNote) {}
    public record Summary(String modelId,int scheduled,int finished,int passed,int failed,int inconclusive,
                          Double averageLatencyMs,Double medianLatencyMs,Double averageTokens,
                          int firstAttemptPasses,int finalPasses,
                          int reviewerCalls,Integer reviewerTokens,Long reviewerLatencyMs,
                          Integer inputTokens,Integer outputTokens,java.math.BigDecimal estimatedCostUsd,
                          java.time.LocalDate pricingAsOf,Integer reviewerInputTokens,Integer reviewerOutputTokens,
                          java.math.BigDecimal reviewerEstimatedCostUsd,
                          int reviewerAssistedRuns,int reviewerAssistedPasses,
                          int reviewerAssistedDefinitiveFailures,int reviewerAssistedInconclusive){}
}
