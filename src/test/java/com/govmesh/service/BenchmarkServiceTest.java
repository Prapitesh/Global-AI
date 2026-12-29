package com.govmesh.service;

import com.govmesh.dto.BenchmarkRequest;
import com.govmesh.dto.TaskRequest;
import com.govmesh.enums.OrchestrationMode;
import com.govmesh.provider.ModelGateway;
import com.govmesh.repository.WorkflowRepository.BatchRow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.NoSuchElementException;
import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BenchmarkServiceTest {
    private final ModelGateway gateway=mock(ModelGateway.class);
    private final WorkflowPersistenceService persistence=mock(WorkflowPersistenceService.class);
    private final ModelGateway.Model localA=new ModelGateway.Model("ollama","Ollama","llama3.2:3b",true,true);
    private final ModelGateway.Model localB=new ModelGateway.Model("ollama-coder","Ollama","qwen2.5-coder:1.5b",true,true);
    private final ModelGateway.Model cloud=new ModelGateway.Model("openai","OpenAI","gpt-4o-mini",false,true);
    private final ModelGateway.Model disabledLocal=new ModelGateway.Model("local-off","Ollama","disabled",true,false);

    @Test
    void rejectsNonLocalDisabledDuplicateOrWrongCountModels(){
        when(gateway.models()).thenReturn(List.of(localA,localB,cloud,disabledLocal));
        var service=new BenchmarkService(persistence,gateway,true);
        assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","openai"),1)));
        assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","ollama"),1)));
        assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","local-off"),1)));
        assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama"),1)));
        assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","ollama-coder","openai"),1)));
        verifyNoInteractions(persistence);
    }

    @Test
    void rejectsUnsupportedTaskContract(){
        when(gateway.models()).thenReturn(List.of(localA,localB));
        var service=new BenchmarkService(persistence,gateway,true);
        var error=assertThrows(IllegalArgumentException.class,()->service.submit(new BenchmarkRequest("NOT_A_TASK",List.of("ollama","ollama-coder"),1)));
        assertEquals("Unsupported taskType",error.getMessage());
        verifyNoInteractions(persistence);
    }

    @Test
    void submitUsesFixedOfflineSingleAttemptContract(){
        when(gateway.models()).thenReturn(List.of(localA,localB));
        when(persistence.createBatch(any(),eq(List.of("ollama","ollama-coder")),eq(2),eq(true),eq("legacy"))).thenReturn("batch-1");
        var service=new BenchmarkService(persistence,gateway,true);
        assertEquals("batch-1",service.submit(new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","ollama-coder"),2)));
        var captor=ArgumentCaptor.forClass(TaskRequest.class);
        verify(persistence).createBatch(captor.capture(),eq(List.of("ollama","ollama-coder")),eq(2),eq(true),eq("legacy"));
        var task=captor.getValue();
        assertEquals("JAVA_PALINDROME",task.taskType());
        assertEquals("EASY",task.difficulty());
        assertEquals("QUALITY",task.preference());
        assertEquals("OFFLINE",task.privacyMode());
        assertEquals(10000,task.maxTokens());
        assertEquals(1,task.maxAttempts());
        assertEquals(120000,task.timeoutMs());
        assertFalse(task.prompt().isBlank());
        assertTrue(task.prompt().contains("two pointers"));
        assertEquals(OrchestrationMode.SINGLE_MODEL,task.orchestrationMode());
    }

    @Test
    void reviewerBenchmarkUsesBoundedRecoveryContract(){
        when(gateway.models()).thenReturn(List.of(localA,localB));
        when(persistence.createBatch(any(),eq(List.of("ollama","ollama-coder")),eq(1),eq(true),eq("legacy"))).thenReturn("batch-review");
        var service=new BenchmarkService(persistence,gateway,true);
        var request=new BenchmarkRequest("JAVA_PALINDROME",List.of("ollama","ollama-coder"),1,OrchestrationMode.REVIEW_ON_FAILURE);
        assertEquals("batch-review",service.submit(request));
        var captor=ArgumentCaptor.forClass(TaskRequest.class);
        verify(persistence).createBatch(captor.capture(),eq(List.of("ollama","ollama-coder")),eq(1),eq(true),eq("legacy"));
        assertEquals(OrchestrationMode.REVIEW_ON_FAILURE,captor.getValue().orchestrationMode());
        assertEquals(2,captor.getValue().maxAttempts());
    }

    @Test
    void summaryClassifiesPassFailInconclusiveAndAveragesReportedMetrics(){
        var rows=List.of(
                new BatchRow("w1","ollama",1,"COMPLETED",100,1000L,"PASS"),
                new BatchRow("w2","ollama",2,"FAILED",300,3000L,"FAIL"),
                new BatchRow("w5","ollama",3,"PARTIAL",150,5000L,"UNKNOWN"),
                new BatchRow("w3","ollama-coder",1,"FAILED",null,null,null),
                new BatchRow("w4","ollama-coder",2,"COMPLETED",200,2000L,"PASS"));
        when(persistence.batch("batch")).thenReturn(rows);
        var result=new BenchmarkService(persistence,gateway,false).get("batch");
        assertFalse(result.simulated());
        assertTrue(result.complete());
        assertEquals(5,result.runs().size());
        assertEquals(2,result.summary().size());

        var ollama=result.summary().stream().filter(s->s.modelId().equals("ollama")).findFirst().orElseThrow();
        assertEquals(3,ollama.scheduled());
        assertEquals(3,ollama.finished());
        assertEquals(1,ollama.passed());
        assertEquals(1,ollama.failed());
        assertEquals(1,ollama.inconclusive());
        assertEquals(3000.0,ollama.averageLatencyMs(),0.0001);
        assertEquals((100+300+150)/3.0,ollama.averageTokens(),0.0001);

        var coder=result.summary().stream().filter(s->s.modelId().equals("ollama-coder")).findFirst().orElseThrow();
        assertEquals(2,coder.scheduled());
        assertEquals(2,coder.finished());
        assertEquals(1,coder.passed());
        assertEquals(0,coder.failed());
        assertEquals(1,coder.inconclusive());
        assertEquals(2000.0,coder.averageLatencyMs(),0.0001);
        assertEquals(200.0,coder.averageTokens(),0.0001);
        assertEquals(0,ollama.reviewerCalls());
        assertNull(ollama.reviewerTokens());
    }

    @Test
    void incompleteBatchReportsFalseAndMissingMetricsStayNull(){
        var rows=List.of(
                new BatchRow("w1","ollama",1,"COMPLETED",100,1000L,"PASS"),
                new BatchRow("w2","ollama-coder",1,"RECEIVED",null,null,null));
        when(persistence.batch("running")).thenReturn(rows);
        var result=new BenchmarkService(persistence,gateway,true).get("running");
        assertTrue(result.simulated());
        assertFalse(result.complete());
        var pending=result.summary().stream().filter(s->s.modelId().equals("ollama-coder")).findFirst().orElseThrow();
        assertEquals(1,pending.scheduled());
        assertEquals(0,pending.finished());
        assertEquals(0,pending.passed());
        assertEquals(0,pending.failed());
        assertEquals(0,pending.inconclusive());
        assertNull(pending.averageLatencyMs());
        assertNull(pending.averageTokens());
    }

    @Test
    void summaryRetainsReviewerOverheadSeparatelyFromGenerationMetrics(){
        var row=new BatchRow("w1","ollama",1,"COMPLETED",250,3000L,"PASS",180,70,new BigDecimal("0.0010"),LocalDate.parse("2026-12-28"),
                1,35,20,15,new BigDecimal("0.0002"),LocalDate.parse("2026-12-28"),500L,
                OrchestrationMode.REVIEW_ON_FAILURE.name(),"FAIL");
        when(persistence.batch("review")).thenReturn(List.of(row));
        var result=new BenchmarkService(persistence,gateway,true).get("review");
        var summary=result.summary().get(0);
        assertEquals(250.0,summary.averageTokens(),0.0001);
        assertEquals(3000.0,summary.averageLatencyMs(),0.0001);
        assertEquals(1,summary.reviewerCalls());
        assertEquals(35,summary.reviewerTokens());
        assertEquals(500L,summary.reviewerLatencyMs());
        assertEquals(180,summary.inputTokens());
        assertEquals(70,summary.outputTokens());
        assertEquals(new BigDecimal("0.0010"),summary.estimatedCostUsd());
        assertEquals(LocalDate.parse("2026-12-28"),summary.pricingAsOf());
        assertEquals(new BigDecimal("0.0002"),summary.reviewerEstimatedCostUsd());
        assertEquals(1,summary.reviewerAssistedRuns());
        assertEquals(1,summary.reviewerAssistedPasses());
        assertEquals(0,summary.reviewerAssistedDefinitiveFailures());
        assertEquals(0,summary.reviewerAssistedInconclusive());
    }

    @Test
    void summaryMarksReviewerTotalsUnknownWhenAnyCallUsageIsUnknown(){
        var rows=List.of(
                new BatchRow("w1","ollama",1,"COMPLETED",250,3000L,"PASS",1,35,500L,
                        OrchestrationMode.REVIEW_ON_FAILURE.name()),
                new BatchRow("w2","ollama",2,"COMPLETED",275,3200L,"PASS",1,null,600L,
                        OrchestrationMode.REVIEW_ON_FAILURE.name()));
        when(persistence.batch("review-unknown")).thenReturn(rows);
        var summary=new BenchmarkService(persistence,gateway,true).get("review-unknown").summary().get(0);
        assertEquals(2,summary.reviewerCalls());
        assertNull(summary.reviewerTokens());
        assertEquals(1100L,summary.reviewerLatencyMs());
    }

    @Test
    void unknownBatchIdPropagatesNoSuchElement(){
        when(persistence.batch("missing")).thenThrow(new NoSuchElementException());
        assertThrows(NoSuchElementException.class,()->new BenchmarkService(persistence,gateway,true).get("missing"));
    }
}
