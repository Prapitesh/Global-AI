package com.govmesh.dto;
import com.govmesh.enums.WorkflowStatus;
import com.govmesh.model.WorkflowData.*;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.sql.Timestamp;
import java.util.List;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record WorkflowResponse(String id,String idemKey,WorkflowStatus status,Timestamp createdAt,boolean cancelled,String resultText,
                               Budget budget,List<Attempt> attempts,List<Verification> verification,List<AgentCall> agentCalls,
                               boolean simulated) {}
