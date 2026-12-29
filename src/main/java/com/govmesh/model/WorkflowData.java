package com.govmesh.model;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.govmesh.enums.AttemptStatus;
import com.govmesh.enums.VerificationOutcome;
import com.govmesh.enums.WorkflowStatus;
import java.sql.Timestamp;

/** Typed read projections for the JDBC schema. Snake-case names preserve the REST contract. */
public final class WorkflowData {
    private WorkflowData() {}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record WorkflowRow(String id,String idemKey,WorkflowStatus status,Timestamp createdAt,boolean cancelled,String resultText){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Budget(String workflowId,int maxTokens,int reserved,int consumed){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Attempt(String id,String workflowId,int attemptNo,String modelId,AttemptStatus status,Long latencyMs,Integer usedTokens,
                          Integer inputTokens,Integer outputTokens,java.math.BigDecimal estimatedCostUsd,java.time.LocalDate pricingAsOf,
                          String candidate,String artifactSha256){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Verification(String id,String attemptId,VerificationOutcome outcome,String evidence,Timestamp createdAt){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record AgentCall(String id,String workflowId,String role,String modelId,String status,Integer tokens,Integer inputTokens,Integer outputTokens,
                            java.math.BigDecimal estimatedCostUsd,java.time.LocalDate pricingAsOf,Long latencyMs,String details,Timestamp createdAt){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Event(long id,String workflowId,String eventType,String details,Timestamp createdAt){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record ModelProfile(String modelId,String difficulty,int samples,int passed,int completed,int calls,long latencyMs){}
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Benchmark(String id,String modelId,String taskType,String outcome,Long latencyMs,Integer tokens,
                            Integer inputTokens,Integer outputTokens,java.math.BigDecimal estimatedCostUsd,
                            java.time.LocalDate pricingAsOf,Timestamp createdAt){}
}
