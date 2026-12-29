package com.govmesh.dto;

import com.govmesh.enums.OrchestrationMode;
import jakarta.validation.constraints.*;

public record TaskRequest(@NotBlank String taskType,@NotBlank String difficulty,@NotBlank String preference,
                          @NotBlank String privacyMode,@NotBlank @Size(max=2000) String prompt,
                          @Min(1) @Max(100000) int maxTokens,@Min(1) @Max(3) int maxAttempts,
                          @Min(1000) @Max(120000) int timeoutMs,@NotNull OrchestrationMode orchestrationMode) {
    public TaskRequest(String taskType,String difficulty,String preference,String privacyMode,String prompt,
                       int maxTokens,int maxAttempts,int timeoutMs){
        this(taskType,difficulty,preference,privacyMode,prompt,maxTokens,maxAttempts,timeoutMs,OrchestrationMode.SINGLE_MODEL);
    }

    public TaskRequest {
        if(orchestrationMode==null)orchestrationMode=OrchestrationMode.SINGLE_MODEL;
    }
}
