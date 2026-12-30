package com.govmesh.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RealEvidenceServiceTest {
    private final RealEvidenceService service = new RealEvidenceService(new ObjectMapper());

    @Test
    @SuppressWarnings("unchecked")
    void replaysRecordedRealEvidenceAndKeepsSimulatedProofsSeparate() {
        Map<String, Object> summary = service.summary();
        assertEquals("RECORDED_REAL_EVIDENCE_REPLAY", summary.get("evidence_type"));
        assertEquals("LOCAL_LIVE_NON_FIXTURE", summary.get("source_mode"));

        Map<String, Object> workflow = (Map<String, Object>) summary.get("workflow");
        assertEquals("real-evidence-workflow.json", workflow.get("source_file"));
        assertEquals(false, workflow.get("simulated"));
        assertEquals("COMPLETED", workflow.get("status"));
        assertEquals("PASS", workflow.get("verification_outcome"));
        assertNotNull(workflow.get("artifact_sha256"));
        assertEquals(true, ((Map<String, Object>) workflow.get("diagnostics")).get("docker_available"));

        Map<String, Object> strategy = (Map<String, Object>) summary.get("strategy");
        assertEquals(false, strategy.get("simulated"));
        assertEquals(4, ((List<?>) strategy.get("rows")).size());

        Map<String, Object> six = (Map<String, Object>) summary.get("six_tasks");
        assertTrue(String.valueOf(six.get("source_file")).startsWith("real-evidence-6tasks"));
        assertFalse(((List<?>) six.get("aggregates")).isEmpty());
        assertTrue(String.valueOf(six.get("note")).contains("fixed self-authored Java contracts"));

        List<Map<String, Object>> simulated = (List<Map<String, Object>>) summary.get("simulated_proofs");
        assertEquals(2, simulated.size());
        assertEquals(List.of("controlled_recovery", "budget_guard"), simulated.stream().map(p -> p.get("key")).toList());
        for (Map<String, Object> proof : simulated) {
            assertEquals(true, proof.get("simulated"), String.valueOf(proof.get("key")));
            assertTrue(String.valueOf(proof.get("note")).startsWith("SIMULATED"), String.valueOf(proof.get("key")));
        }
    }

    @Test
    void rawAccessIsWhitelisted() {
        assertTrue(service.raw("real-evidence-workflow.json").isPresent());
        assertFalse(service.raw("../application.properties").isPresent());
        assertFalse(service.raw("unknown.json").isPresent());
    }
}
