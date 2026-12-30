package com.govmesh.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only replay of checked-in evidence bundles. The public Render instance cannot run
 * Ollama or Docker, so the live UI must distinguish recorded real local runs from the
 * fixture-only live simulator. Nothing here executes a model or verifier.
 */
@Service
public class RealEvidenceService {
    private static final Set<String> RAW_FILES = Set.of(
            "real-evidence-workflow.json",
            "real-evidence-plan-review.json",
            "real-evidence-strategy.json",
            "real-evidence-6tasks.json",
            "real-evidence-6tasks-3reps.json",
            "evidence-controlled-recovery.json",
            "evidence-budget-guard.json",
            "evidence-environment.json");

    private final ObjectMapper json;

    public RealEvidenceService(ObjectMapper json) {
        this.json = json;
    }

    public Map<String, Object> summary() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("evidence_type", "RECORDED_REAL_EVIDENCE_REPLAY");
        out.put("generated_at", Instant.now().toString());
        out.put("source_mode", "LOCAL_LIVE_NON_FIXTURE");
        out.put("note", "Recorded with local Ollama models and the isolated Docker verifier (govmesh.fixture=false). "
                + "The free public instance replays these checked-in JSON bundles; it does not execute real models or Docker. "
                + "Simulated fixture proofs are labeled separately.");
        out.put("workflow", workflowSummary("real-evidence-workflow.json"));
        out.put("plan_review", planReviewSummary());
        out.put("strategy", strategySummary());
        out.put("six_tasks", sixTasksSummary());
        out.put("simulated_proofs", List.of(controlledRecoverySummary(), budgetGuardSummary()));
        out.put("environment", environmentSummary());
        List<String> rawFiles = new ArrayList<>();
        for (String name : List.of(
                "real-evidence-workflow.json",
                "real-evidence-plan-review.json",
                "real-evidence-strategy.json",
                sixTasksSourceFile(),
                "evidence-controlled-recovery.json",
                "evidence-budget-guard.json",
                "evidence-environment.json")) {
            if (loadOptional(name).isPresent()) rawFiles.add(name);
        }
        out.put("raw_files", rawFiles);
        return out;
    }

    public Optional<JsonNode> raw(String name) {
        if (!RAW_FILES.contains(name)) return Optional.empty();
        return loadOptional(name);
    }

    private Map<String, Object> planReviewSummary() {
        if (loadOptional("real-evidence-plan-review.json").isEmpty()) return null;
        return workflowSummary("real-evidence-plan-review.json");
    }

    private Map<String, Object> workflowSummary(String file) {
        JsonNode root = load(file);
        JsonNode workflow = root.path("workflow");
        JsonNode attempts = workflow.path("attempts");
        JsonNode firstAttempt = attempts.path(0);
        JsonNode lastAttempt = attempts.path(Math.max(0, attempts.size() - 1));
        JsonNode verifications = workflow.path("verification");
        JsonNode lastVerification = verifications.path(Math.max(0, verifications.size() - 1));
        JsonNode diagnostics = root.path("diagnostics");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source_file", file);
        out.put("exported_at", root.path("exported_at").asText(null));
        out.put("workflow_id", workflow.path("id").asText(null));
        out.put("status", workflow.path("status").asText(null));
        out.put("simulated", workflow.path("simulated").asBoolean(false));
        out.put("model_id", firstAttempt.path("model_id").asText(null));
        out.put("final_attempt_model_id", lastAttempt.path("model_id").asText(null));
        out.put("latency_ms", lastAttempt.path("latency_ms").isMissingNode() || lastAttempt.path("latency_ms").isNull() ? null : lastAttempt.path("latency_ms").asLong());
        out.put("used_tokens", lastAttempt.path("used_tokens").isMissingNode() || lastAttempt.path("used_tokens").isNull() ? null : lastAttempt.path("used_tokens").asInt());
        out.put("attempt_count", attempts.size());
        out.put("artifact_sha256", lastAttempt.path("artifact_sha256").asText(null));
        out.put("candidate", lastAttempt.path("candidate").asText(null));
        out.put("verification_outcome", lastVerification.path("outcome").asText(null));
        out.put("verification_evidence", lastVerification.path("evidence").asText(null));
        out.put("manifest_mode", root.path("manifest").path("mode").asText(null));
        out.put("manifest_note", root.path("manifest").path("note").asText(null));
        List<Map<String, Object>> agentCalls = new ArrayList<>();
        Map<String, Object> plannerCall = null;
        int reviewerCalls = 0;
        for (JsonNode call : workflow.path("agent_calls")) {
            String role = call.path("role").asText("");
            if ("PLANNER".equals(role) && plannerCall == null) {
                plannerCall = new LinkedHashMap<>();
                plannerCall.put("model_id", call.path("model_id").asText(null));
                plannerCall.put("status", call.path("status").asText(null));
                plannerCall.put("tokens", call.path("tokens").isNumber() ? call.path("tokens").asInt() : null);
                plannerCall.put("latency_ms", call.path("latency_ms").isNumber() ? call.path("latency_ms").asLong() : null);
                plannerCall.put("details", call.path("details").asText(null));
                out.put("planner", plannerCall);
            }
            if ("REVIEWER".equals(role)) reviewerCalls++;
            Map<String, Object> agent = new LinkedHashMap<>();
            agent.put("role", role);
            agent.put("model_id", call.path("model_id").asText(null));
            agent.put("status", call.path("status").asText(null));
            agent.put("tokens", call.path("tokens").isNumber() ? call.path("tokens").asInt() : null);
            agent.put("latency_ms", call.path("latency_ms").isNumber() ? call.path("latency_ms").asLong() : null);
            agentCalls.add(agent);
        }
        out.put("reviewer_calls", reviewerCalls);
        out.put("agent_calls", agentCalls);
        Map<String, Object> diag = new LinkedHashMap<>();
        diag.put("fixture_mode", diagnostics.path("fixtureMode").asBoolean(false));
        diag.put("docker_enabled", diagnostics.path("dockerEnabled").asBoolean(false));
        diag.put("docker_available", diagnostics.path("dockerAvailable").asBoolean(false));
        diag.put("java_image", diagnostics.path("javaImage").asText(null));
        diag.put("java_image_present", diagnostics.path("javaImagePresent").asBoolean(false));
        diag.put("network_isolation", diagnostics.path("networkIsolation").asBoolean(false));
        out.put("diagnostics", diag);
        return out;
    }

    private Map<String, Object> strategySummary() {
        JsonNode root = load("real-evidence-strategy.json");
        JsonNode comparison = root.path("comparison");
        JsonNode manifest = comparison.path("manifest");
        List<Map<String, Object>> rows = json.convertValue(comparison.path("summary"), new TypeReference<>() {});
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source_file", "real-evidence-strategy.json");
        out.put("exported_at", root.path("exported_at").asText(null));
        out.put("simulated", comparison.path("simulated").asBoolean(false));
        out.put("complete", comparison.path("complete").asBoolean(false));
        out.put("task_type", manifest.path("taskType").asText(null));
        out.put("repetitions", manifest.path("repetitions").asInt(1));
        out.put("strategies", comparison.path("summary").size());
        out.put("rows", rows);
        out.put("manifest_note", manifest.path("evidenceNote").asText(null));
        out.put("note", "Fixed-contract 4-strategy comparison: two fixed model baselines, adaptive router, and adaptive router + bounded recovery. Small sample; not a general leaderboard.");
        return out;
    }

    private String sixTasksSourceFile() {
        Optional<JsonNode> three = loadOptional("real-evidence-6tasks-3reps.json");
        if (three.isPresent() && three.get().path("complete").asBoolean(false)) return "real-evidence-6tasks-3reps.json";
        return "real-evidence-6tasks.json";
    }

    private Map<String, Object> sixTasksSummary() {
        String source = sixTasksSourceFile();
        JsonNode root = load(source);
        if (root.has("comparisons")) return sixTasksV2(source, root);
        return sixTasksV1(source, root);
    }

    private static final class Aggregate {
        final String modelId;
        final String mode;
        int scheduled;
        int passed;
        int failed;
        int inconclusive;
        int reviewerCalls;
        int reviewerAssistedRuns;
        int reviewerAssistedPasses;
        final List<Double> latencies = new ArrayList<>();
        Aggregate(String modelId, String mode) { this.modelId = modelId; this.mode = mode; }
    }

    private static final Comparator<Aggregate> AGG_ORDER = Comparator
            .comparingInt((Aggregate a) -> switch (a.mode) {
                case "SINGLE_MODEL" -> 0;
                case "REVIEW_ON_FAILURE" -> 1;
                default -> 2;
            })
            .thenComparing(a -> a.modelId);

    private Map<String, Object> sixTasksV2(String source, JsonNode root) {
        Map<String, Aggregate> aggregates = new LinkedHashMap<>();
        Map<String, String> modelNames = new LinkedHashMap<>();
        for (JsonNode model : root.path("models")) {
            String id = model.path("id").asText("");
            String name = model.path("name").asText("");
            if (!id.isBlank()) {
                modelNames.put(id, name);
                modelNames.putIfAbsent(name, id);
            }
        }
        int comparisons = 0;
        for (JsonNode comparison : root.path("comparisons")) {
            comparisons++;
            String mode = comparison.path("orchestrationMode").asText("");
            for (JsonNode run : comparison.path("result").path("runs")) {
                String modelId = run.path("modelId").asText("unknown");
                Aggregate agg = aggregates.computeIfAbsent(modelId + "|" + mode, k -> new Aggregate(modelId, mode));
                agg.scheduled++;
                String status = run.path("status").asText("");
                String outcome = run.path("outcome").asText("");
                if ("COMPLETED".equals(status) && "PASS".equals(outcome)) agg.passed++;
                else if ("FAIL".equals(outcome)) agg.failed++;
                else agg.inconclusive++;
                if (run.hasNonNull("latencyMs")) agg.latencies.add(run.path("latencyMs").asDouble());
                int reviewerCalls = run.path("reviewerCalls").asInt(0);
                agg.reviewerCalls += reviewerCalls;
                if (reviewerCalls > 0 && "FAIL".equals(run.path("initialOutcome").asText(""))) {
                    agg.reviewerAssistedRuns++;
                    if ("COMPLETED".equals(status) && "PASS".equals(outcome)) agg.reviewerAssistedPasses++;
                }
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int totalReviewerAssistedRuns = 0;
        int totalReviewerAssistedPasses = 0;
        for (Aggregate agg : aggregates.values().stream().sorted(AGG_ORDER).toList()) {
            totalReviewerAssistedRuns += agg.reviewerAssistedRuns;
            totalReviewerAssistedPasses += agg.reviewerAssistedPasses;
            rows.add(aggregateRow(agg, modelNames.get(agg.modelId)));
        }
        int reps = root.path("repetitionsPerTaskAndMode").asInt(1);
        int tasks = root.path("tasks").size();
        int modes = root.path("modes").size();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source_file", source);
        out.put("schema_version", 2);
        out.put("run_label", root.path("runLabel").asText(null));
        out.put("generated_at_utc", root.path("generatedAtUtc").asText(null));
        out.put("complete", root.path("complete").asBoolean(false));
        out.put("repetitions", reps);
        out.put("tasks", root.path("tasks"));
        out.put("modes", root.path("modes"));
        out.put("model_ids", root.path("models").findValuesAsText("id"));
        out.put("comparisons", comparisons);
        out.put("aggregates", rows);
        out.put("total_reviewer_assisted_runs", totalReviewerAssistedRuns);
        out.put("total_reviewer_assisted_passes", totalReviewerAssistedPasses);
        out.put("negative_recovery_result", totalReviewerAssistedRuns > 0 && totalReviewerAssistedPasses == 0);
        out.put("note", sampleNote(tasks, reps, modes, totalReviewerAssistedRuns, totalReviewerAssistedPasses));
        return out;
    }

    private Map<String, Object> sixTasksV1(String source, JsonNode root) {
        Map<String, Aggregate> aggregates = new LinkedHashMap<>();
        Set<String> tasks = new LinkedHashSet<>();
        Set<String> modes = new LinkedHashSet<>();
        Set<String> modelIds = new LinkedHashSet<>();
        for (JsonNode result : root.path("results")) {
            String task = result.path("task").asText("");
            String mode = result.path("mode").asText("");
            tasks.add(task);
            modes.add(mode);
            for (JsonNode summary : result.path("summary")) {
                String modelId = summary.path("modelId").asText("unknown");
                modelIds.add(modelId);
                Aggregate agg = aggregates.computeIfAbsent(modelId + "|" + mode, k -> new Aggregate(modelId, mode));
                agg.scheduled += summary.path("scheduled").asInt(0);
                agg.passed += summary.path("finalPasses").asInt(0);
                agg.failed += summary.path("failed").asInt(0);
                agg.inconclusive += summary.path("inconclusive").asInt(0);
                agg.reviewerCalls += summary.path("reviewerCalls").asInt(0);
                agg.reviewerAssistedRuns += summary.path("reviewerAssistedRuns").asInt(0);
                agg.reviewerAssistedPasses += summary.path("reviewerAssistedPasses").asInt(0);
                if (summary.hasNonNull("averageLatencyMs")) agg.latencies.add(summary.path("averageLatencyMs").asDouble());
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        int totalReviewerAssistedRuns = 0;
        int totalReviewerAssistedPasses = 0;
        for (Aggregate agg : aggregates.values().stream().sorted(AGG_ORDER).toList()) {
            totalReviewerAssistedRuns += agg.reviewerAssistedRuns;
            totalReviewerAssistedPasses += agg.reviewerAssistedPasses;
            Map<String, Object> row = aggregateRow(agg, null);
            row.put("latency_basis", "mean of per-task average latency in this 1-rep bundle");
            rows.add(row);
        }
        int reps = root.path("repetitions").asInt(1);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source_file", source);
        out.put("schema_version", 1);
        out.put("complete", true);
        out.put("repetitions", reps);
        out.put("tasks", new ArrayList<>(tasks));
        out.put("modes", new ArrayList<>(modes));
        out.put("model_ids", new ArrayList<>(modelIds));
        out.put("comparisons", root.path("results").size());
        out.put("aggregates", rows);
        out.put("total_reviewer_assisted_runs", totalReviewerAssistedRuns);
        out.put("total_reviewer_assisted_passes", totalReviewerAssistedPasses);
        out.put("negative_recovery_result", totalReviewerAssistedRuns > 0 && totalReviewerAssistedPasses == 0);
        out.put("note", sampleNote(tasks.size(), reps, modes.size(), totalReviewerAssistedRuns, totalReviewerAssistedPasses));
        return out;
    }

    private Map<String, Object> aggregateRow(Aggregate agg, String modelName) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("model_id", agg.modelId);
        if (modelName != null && !modelName.isBlank()) row.put("model_name", modelName);
        row.put("mode", agg.mode);
        row.put("scheduled", agg.scheduled);
        row.put("passed", agg.passed);
        row.put("failed", agg.failed);
        row.put("inconclusive", agg.inconclusive);
        int outcomes = agg.passed + agg.failed + agg.inconclusive;
        row.put("pass_rate", outcomes > 0 ? round4(agg.passed / (double) outcomes) : null);
        double[] wilson = wilson(agg.passed, agg.passed + agg.failed);
        row.put("wilson95_low", wilson == null ? null : round4(wilson[0]));
        row.put("wilson95_high", wilson == null ? null : round4(wilson[1]));
        row.put("latency_median_ms", percentile(agg.latencies, 0.50));
        row.put("latency_p95_ms", percentile(agg.latencies, 0.95));
        row.put("reviewer_calls", agg.reviewerCalls);
        row.put("reviewer_assisted_runs", agg.reviewerAssistedRuns);
        row.put("reviewer_assisted_passes", agg.reviewerAssistedPasses);
        return row;
    }

    private static String sampleNote(int tasks, int reps, int modes, int reviewerRuns, int reviewerPasses) {
        String note = tasks + " tasks x " + reps + " repetition(s) x " + modes + " mode(s); fixed self-authored Java contracts. "
                + "Wilson 95% intervals are descriptive trial-level intervals, not a population/general coding claim.";
        if (reviewerRuns > 0 && reviewerPasses == 0) {
            note += " No reviewer-assisted recovery passes were observed in this sample; reported as-is.";
        } else if (reviewerRuns > 0) {
            note += " Reviewer-assisted recovery passes: " + reviewerPasses + "/" + reviewerRuns + ".";
        }
        return note;
    }

    private Map<String, Object> controlledRecoverySummary() {
        JsonNode root = load("evidence-controlled-recovery.json");
        JsonNode workflow = root.path("workflow");
        List<String> outcomes = new ArrayList<>();
        for (JsonNode verification : workflow.path("verification")) outcomes.add(verification.path("outcome").asText());
        List<String> agentCalls = new ArrayList<>();
        for (JsonNode call : workflow.path("agent_calls")) {
            agentCalls.add(call.path("role").asText() + ":" + call.path("model_id").asText() + ":" + call.path("status").asText());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", "controlled_recovery");
        out.put("title", "Controlled recovery state machine");
        out.put("source_file", "evidence-controlled-recovery.json");
        out.put("purpose", root.path("purpose").asText(null));
        out.put("simulated", workflow.path("simulated").asBoolean(true));
        out.put("status", workflow.path("status").asText(null));
        out.put("attempts", workflow.path("attempts").size());
        out.put("verification_outcomes", outcomes);
        out.put("agent_calls", agentCalls);
        out.put("note", "SIMULATED fixture proof: first attempt fails, reviewer agent is called, second attempt passes verification. Demonstrates control flow only, not real model recovery.");
        return out;
    }

    private Map<String, Object> budgetGuardSummary() {
        JsonNode root = load("evidence-budget-guard.json");
        JsonNode workflow = root.path("workflow");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", "budget_guard");
        out.put("title", "Budget guard stops before provider call");
        out.put("source_file", "evidence-budget-guard.json");
        out.put("purpose", root.path("purpose").asText(null));
        out.put("simulated", workflow.path("simulated").asBoolean(true));
        out.put("status", workflow.path("status").asText(null));
        out.put("result_text", workflow.path("result_text").asText(null));
        out.put("attempts", workflow.path("attempts").size());
        out.put("note", "SIMULATED fixture proof that an insufficient token budget produces PARTIAL before any provider call.");
        return out;
    }

    private Map<String, Object> environmentSummary() {
        JsonNode root = load("evidence-environment.json");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("source_file", "evidence-environment.json");
        out.put("exported_at", root.path("exported_at").asText(null));
        out.put("os", root.path("os").asText(null));
        out.put("java", root.path("java").asText(null));
        out.put("docker_server", root.path("docker_server").asText(null));
        out.put("ollama_version", root.path("ollama_version").asText(null));
        out.put("models", root.path("models"));
        out.put("images", root.path("images"));
        out.put("notes", root.path("notes"));
        return out;
    }

    private Optional<JsonNode> loadOptional(String name) {
        ClassPathResource resource = new ClassPathResource("evidence/" + name);
        if (!resource.exists()) return Optional.empty();
        try (InputStream in = resource.getInputStream()) {
            return Optional.of(json.readTree(in));
        } catch (Exception error) {
            return Optional.empty();
        }
    }

    private JsonNode load(String name) {
        return loadOptional(name).orElseThrow(() -> new IllegalStateException("Required evidence resource missing: " + name));
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private static double[] wilson(int successes, int samples) {
        if (samples <= 0) return null;
        double z = 1.96;
        double p = successes / (double) samples;
        double denom = 1 + (z * z / samples);
        double center = (p + (z * z / (2 * samples))) / denom;
        double margin = (z * Math.sqrt((p * (1 - p) / samples) + (z * z / (4 * samples * samples)))) / denom;
        return new double[]{Math.max(0, center - margin), Math.min(1, center + margin)};
    }

    private static Double percentile(List<Double> values, double percentile) {
        if (values.isEmpty()) return null;
        List<Double> sorted = values.stream().sorted().toList();
        int rank = (int) Math.ceil(percentile * sorted.size());
        int index = Math.max(0, Math.min(sorted.size() - 1, rank - 1));
        return Math.round(sorted.get(index) * 10.0) / 10.0;
    }
}
