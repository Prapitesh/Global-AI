package com.govmesh.dto;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import com.govmesh.model.WorkflowData.ModelProfile;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record ModelProfileView(
        String modelId,
        String difficulty,
        int samples,
        int passed,
        int completed,
        int calls,
        long latencyMs,
        double passRate,
        String confidence,
        boolean coldStart,
        String evidenceType,
        String evidenceNote
) {
    public static ModelProfileView from(ModelProfile p) {
        double passRate = p.samples() <= 0 ? 0.0 : (double) p.passed() / p.samples();
        boolean coldStart = p.samples() < 5;
        String confidence;
        if (p.samples() == 0) confidence = "NO_DATA";
        else if (p.samples() < 5) confidence = "LOW_COLD_START";
        else if (p.samples() < 15) confidence = "LIMITED";
        else confidence = "MODERATE_SAMPLE";
        String note = p.samples() == 0
                ? "No observed outcomes yet; routing uses a neutral prior."
                : "Based on " + p.samples() + " observed sample(s). Sparse profiles are not reliable rankings.";
        return new ModelProfileView(p.modelId(), p.difficulty(), p.samples(), p.passed(), p.completed(), p.calls(), p.latencyMs(),
                Math.round(passRate * 1000.0) / 1000.0, confidence, coldStart, "CALIBRATION_PROFILE_OBSERVATION", note);
    }
}
