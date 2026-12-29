package com.govmesh.dto;

import com.govmesh.enums.OrchestrationMode;
import jakarta.validation.constraints.*;
import java.util.List;

public record BenchmarkRequest(@NotBlank String taskType,@NotNull @Size(min=2,max=2) List<@NotBlank String> modelIds,
                               @Min(1) @Max(3) int repetitions,@NotNull OrchestrationMode orchestrationMode){
    public BenchmarkRequest(String taskType,List<String> modelIds,int repetitions){
        this(taskType,modelIds,repetitions,OrchestrationMode.SINGLE_MODEL);
    }

    public BenchmarkRequest {
        if(orchestrationMode==null)orchestrationMode=OrchestrationMode.SINGLE_MODEL;
    }
}
