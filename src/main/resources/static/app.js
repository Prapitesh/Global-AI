const $ = (selector) => document.querySelector(selector);
let activeWorkflow = null;
let activeContract = null;
let pollTimer = null;
let streamController = null;
const contractPrompts = {
  JAVA_SECOND_LARGEST: "Find the second-largest distinct integer. Handle duplicates, negatives, and Integer.MIN_VALUE.",
  JAVA_PALINDROME: "Check exact, case-sensitive UTF-16 palindrome equality. Empty input is true; null must be rejected.",
  JAVA_ARRAY_SUM: "Sum every int into a long. Empty input returns zero; null must be rejected.",
  JAVA_BALANCED_DELIMITERS: "Check properly nested (), [] and {}; ignore other characters and reject null.",
  JAVA_ROTATE_RIGHT: "Return a new array rotated right by k. Support empty arrays and large nonnegative k; reject null and negative k.",
  JAVA_RUN_LENGTH_ENCODE: "Encode consecutive UTF-16 character runs as character plus decimal count; reject null."
};

function authHeaders(extra = {}) {
  const token = sessionStorage.getItem("govmesh-token") || $("#apiToken").value.trim();
  return token ? { ...extra, Authorization: `Bearer ${token}` } : extra;
}

async function api(path, options = {}) {
  const response = await fetch(path, {
    ...options,
    headers: authHeaders(options.headers || {})
  });
  if (!response.ok) {
    let message = `HTTP ${response.status}`;
    try { message = (await response.json()).error || message; } catch (_) {}
    if (response.status === 401) {
      message = "Unauthorized (the public simulated demo needs no token; for a token-protected server enter the bearer token in API access).";
    }
    throw new Error(message);
  }
  return response;
}

function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, (char) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#039;"
  })[char]);
}

function formatCost(value) {
  if (value == null || value === "" || Number.isNaN(Number(value))) return "unknown";
  return `$${Number(value).toFixed(4)}`;
}

function statusClass(status) {
  return ["COMPLETED", "PASS"].includes(status) ? "good" : ["FAILED", "PARTIAL", "VERIFIER_ERROR"].includes(status) ? "bad" : "active";
}

async function refreshSystem() {
  try {
    const response = await api("/api/health");
    const body = await response.json();
    $("#systemStatus").textContent = body.status;
  } catch (error) {
    $("#systemStatus").textContent = "Access required";
  }
  await refreshModels();
  await refreshBenchmarks();
}

async function refreshModels() {
  try {
    const [models, profiles] = await Promise.all([
      api("/api/models").then((r) => r.json()),
      api("/api/models/profiles").then((r) => r.json())
    ]);
    $("#modelGrid").innerHTML = models.map((model) => `
      <article class="model-card ${model.enabled ? "" : "disabled"}">
        <div class="model-card-head"><span>${escapeHtml(model.provider)}</span><span class="enabled-badge ${model.enabled ? "" : "disabled-badge"}">${model.enabled ? "ENABLED" : "UNAVAILABLE"}</span></div>
        <h3>${escapeHtml(model.id)}</h3><p>${escapeHtml(model.name)}</p>
      </article>`).join("");
        $("#profileRows").innerHTML = profiles.map((profile) => {
      const avg = profile.completed ? Math.round(profile.latency_ms / profile.completed) : "—";
      const confidence = profile.confidence || (profile.samples < 5 ? "LOW_COLD_START" : "OK");
      const cold = profile.cold_start ? "cold-start" : "warm";
      return `<tr>
        <td>${escapeHtml(profile.model_id)}</td>
        <td>${escapeHtml(profile.difficulty)}</td>
        <td>${profile.calls}</td>
        <td>${profile.completed}</td>
        <td>${profile.samples}</td>
        <td>${profile.passed}</td>
        <td>${avg}</td>
        <td><span class="confidence-pill ${escapeHtml(confidence.toLowerCase())}">${escapeHtml(confidence)}</span><div class="small-note">${escapeHtml(cold)}${profile.evidence_note ? " · " + escapeHtml(profile.evidence_note) : ""}</div></td>
      </tr>`;
    }).join("") || `<tr><td colspan="8">No profile observations. Cold start: router uses neutral prior until real outcomes are observed.</td></tr>`;
  } catch (error) {
    $("#modelGrid").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

async function refreshBenchmarks() {
  try {
    const rows = await api("/api/benchmarks").then((r) => r.json());
    if (!rows.length) return;
    $("#benchmarkGrid").innerHTML = rows.slice(0, 6).map((row) => `
      <article class="benchmark-card">
        <h3>${escapeHtml(row.model_id)}</h3>
        <div class="benchmark-stat"><span>Outcome</span><strong>${escapeHtml(row.outcome)}</strong></div>
        <div class="benchmark-stat"><span>Latency</span><strong>${row.latency_ms == null ? "unknown" : row.latency_ms + " ms"}</strong></div>
        <div class="benchmark-stat"><span>Tokens</span><strong>${row.tokens == null ? "unknown" : row.tokens}</strong></div>
      </article>`).join("");
  } catch (_) {}
}

function preset(type) {
  const prompt = $("#prompt");
  if (type === "normal") {
    $("#taskType").value = "JAVA_SECOND_LARGEST";
    prompt.value = contractPrompts.JAVA_SECOND_LARGEST;
    $("#privacyMode").value = "ANY"; $("#maxTokens").value = "5000"; $("#maxAttempts").value = "2";
    $("#orchestrationMode").value = "SINGLE_MODEL";
  } else if (type === "recovery") {
    $("#taskType").value = "JAVA_SECOND_LARGEST";
    prompt.value = "FAULT_FIRST: Find the second-largest distinct integer and recover after one independent verification failure.";
    $("#privacyMode").value = "ANY"; $("#maxTokens").value = "5000"; $("#maxAttempts").value = "2";
    $("#orchestrationMode").value = "REVIEW_ON_FAILURE";
  } else if (type === "budget") {
    $("#taskType").value = "JAVA_SECOND_LARGEST";
    prompt.value = "tiny budget guard scenario";
    $("#privacyMode").value = "ANY"; $("#maxTokens").value = "100"; $("#maxAttempts").value = "1";
    $("#orchestrationMode").value = "SINGLE_MODEL";
  } else if (type === "offline") {
    prompt.value = "Offline-only Java array sum with no cloud fallback.";
    $("#taskType").value = "JAVA_ARRAY_SUM"; $("#privacyMode").value = "OFFLINE";
    $("#maxTokens").value = "5000"; $("#maxAttempts").value = "1";
    $("#orchestrationMode").value = "SINGLE_MODEL";
  }
}

async function submitWorkflow(event) {
  event.preventDefault();
  $("#submitButton").disabled = true;
  $("#submitButton").querySelector("span").textContent = "Submitting...";
  try {
    const body = {
      taskType: $("#taskType").value,
      difficulty: $("#difficulty").value,
      preference: $("#preference").value,
      privacyMode: $("#privacyMode").value,
      prompt: $("#prompt").value,
      maxTokens: Number($("#maxTokens").value),
      maxAttempts: Number($("#maxAttempts").value),
      timeoutMs: Number($("#timeoutMs").value),
      orchestrationMode: $("#orchestrationMode").value
    };
    const response = await api("/api/workflows", {
      method: "POST",
      headers: { "Content-Type": "application/json", "Idempotency-Key": crypto.randomUUID() },
      body: JSON.stringify(body)
    });
    const accepted = await response.json();
    activeWorkflow = accepted.id;
    activeContract = body;
    $("#workflowTitle").textContent = accepted.id.slice(0, 8);
    $("#cancelButton").disabled = false;
    $("#exportEvidence").disabled = false;
    $("#timeline").innerHTML = `<div class="empty-state">Workflow accepted. Connecting evidence streamâ€¦</div>`;
    startPolling();
    startStream();
  } catch (error) {
    $("#timeline").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  } finally {
    $("#submitButton").disabled = false;
    $("#submitButton").querySelector("span").textContent = "Execute workflow";
  }
}

async function loadWorkflow() {
  if (!activeWorkflow) return;
  try {
    const status = await api(`/api/workflows/${activeWorkflow}`).then((r) => r.json());
    renderWorkflow(status);
  } catch (error) {
    $("#timeline").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

function renderWorkflow(status) {
  $("#statusMetric").textContent = status.status;
  $("#statusMetric").className = statusClass(status.status);
  $("#tokensMetric").textContent = `${status.budget?.consumed ?? 0} / ${status.budget?.max_tokens ?? 0}`;
  $("#attemptsMetric").textContent = status.attempts?.length ?? 0;
  const verification = status.verification?.length ? status.verification[status.verification.length - 1] : null;
  $("#evidenceMetric").textContent = verification?.outcome ?? "PENDING";
  $("#modePill").textContent = status.simulated ? "SIMULATED DEMO" : "LIVE PROVIDER";
  $("#modePill").className = status.simulated ? "mode-pill" : "mode-pill live";

  const attempts = status.attempts || [];
  const latestAttempt = attempts.length ? attempts[attempts.length - 1] : null;
  if (latestAttempt?.candidate) {
    $("#codeView").innerHTML = `<code>${escapeHtml(latestAttempt.candidate)}</code>`;
    $("#copyButton").disabled = false;
  }
  $("#evidenceList").innerHTML = `
    <div><dt>Outcome</dt><dd>${escapeHtml(verification?.outcome || "PENDING")}</dd></div>
    <div><dt>SHA-256</dt><dd>${escapeHtml(latestAttempt?.artifact_sha256 || "—")}</dd></div>
    <div><dt>Token usage</dt><dd>${latestAttempt?.used_tokens ?? "unknown"}</dd></div>
    <div><dt>Latency</dt><dd>${latestAttempt?.latency_ms == null ? "—" : latestAttempt.latency_ms + " ms"}</dd></div>`;
  const agentCalls = status.agent_calls || [];
  $("#agentCalls").innerHTML = agentCalls.length ? agentCalls.map((call) => `
    <div class="agent-call"><span><strong>${escapeHtml(call.role)}</strong> · ${escapeHtml(call.model_id)} · ${escapeHtml(call.status)}</span><span>${call.tokens == null ? "usage unknown" : call.tokens + " tokens"}</span></div>`).join("")
    : `<div class="agent-call">No reviewer-agent calls for this workflow.</div>`;

  if (["COMPLETED","FAILED","PARTIAL","CANCELLED","INTERRUPTED"].includes(status.status)) {
    clearInterval(pollTimer);
    $("#cancelButton").disabled = true;
  }
  renderTrace(status);
}

async function renderTrace(status) {
  try {
    const trace = await api(`/api/workflows/${activeWorkflow}/trace`).then((r) => r.json());
    if (!trace.length) return;
    $("#timeline").innerHTML = trace.map((event) => `
      <div class="timeline-item">
        <span class="timeline-node"></span>
        <span class="timeline-type">${escapeHtml(event.event_type)}</span>
        <span class="timeline-detail">${escapeHtml(event.details)}</span>
      </div>`).join("");
  } catch (_) {}
}

function startPolling() {
  clearInterval(pollTimer);
  loadWorkflow();
  pollTimer = setInterval(loadWorkflow, 2000);
}

async function startStream() {
  if (streamController) streamController.abort();
  streamController = new AbortController();
  try {
    const token = sessionStorage.getItem("govmesh-token") || $("#apiToken").value.trim();
    const headers = token ? { Authorization: `Bearer ${token}` } : {};
    const response = await fetch(`/api/workflows/${activeWorkflow}/events`, { headers, signal: streamController.signal });
    if (!response.ok) return;
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      if (buffer.includes("\n\n")) {
        buffer = "";
        loadWorkflow();
      }
    }
  } catch (_) {}
}

async function cancelWorkflow() {
  if (!activeWorkflow) return;
  try {
    await api(`/api/workflows/${activeWorkflow}/cancel`, { method: "POST" });
  } catch (error) {
    $("#timeline").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

async function exportEvidence() {
  if (!activeWorkflow) return;
  try {
    const [workflow, trace, diagnostics] = await Promise.all([
      api(`/api/workflows/${activeWorkflow}`).then((r) => r.json()),
      api(`/api/workflows/${activeWorkflow}/trace`).then((r) => r.json()),
      api(`/api/diagnostics`).then((r) => r.json()).catch(() => null)
    ]);
    const evidence = {
      exported_at: new Date().toISOString(),
      evidence_type: "WORKFLOW_RUN_EVIDENCE",
      workflow_id: activeWorkflow,
      manifest: {
        system: "GovMesh",
        mode: diagnostics?.fixtureMode ? "FIXTURE_SIMULATED" : "REAL_PROVIDER_OR_LOCAL",
        task_type: workflow.task_type || workflow.taskType || null,
        orchestration_mode: workflow.orchestration_mode || workflow.orchestrationMode || null,
        note: "Fixture evidence is simulated flow evidence. Real runs require non-fixture profile + provider/verifier availability."
      },
      diagnostics,
      workflow,
      trace
    };
    const blob = new Blob([JSON.stringify(evidence, null, 2)], { type: "application/json" });
    const link = document.createElement("a");
    link.href = URL.createObjectURL(blob);
    link.download = `govmesh-evidence-${activeWorkflow}.json`;
    link.click();
    URL.revokeObjectURL(link.href);
  } catch (error) {
    $("#timeline").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

async function runBenchmark() {
  try {
    $("#runBenchmark").disabled = true;
    const models = await api("/api/models").then((r) => r.json());
    const enabled = models.filter((model) => model.enabled && model.local).map((model) => model.id);
    if (enabled.length < 2) throw new Error("Two enabled local models are required");
    const response = await api("/api/benchmarks/comparisons", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ taskType: $("#benchmarkTaskType").value, modelIds: enabled.slice(0, 2), repetitions: 1, orchestrationMode: $("#benchmarkMode").value })
    });
    const accepted = await response.json();
    let complete = false;
    for (let i = 0; i < 100; i++) {
      const comparison = await api(`/api/benchmarks/comparisons/${accepted.id}`).then((r) => r.json());
      complete = comparison.complete;
      if (complete) {
        $("#benchmarkNotice").textContent = comparison.simulated
          ? "SIMULATED FIXTURES — demonstrates controller flow only; it is not model-quality evidence."
          : "Live provider observations. Candidate-call latency/tokens and reviewer-call overhead are reported separately; sample size is small.";
        window.__lastBenchmarkComparison = comparison;
        const manifest = comparison.manifest || {};
        const manifestEl = $("#benchmarkManifest");
        if (manifestEl) manifestEl.textContent = `Manifest: task=${manifest.taskType ?? "n/a"}, mode=${manifest.orchestrationMode ?? "n/a"}, repetitions=${manifest.repetitions ?? "n/a"}, maxTokens=${manifest.maxTokens ?? "n/a"}, timeoutMs=${manifest.timeoutMs ?? "n/a"}, fixture=${comparison.simulated}, promptSha256=${manifest.promptSha256 ?? "n/a"}, createdAt=${manifest.createdAt ?? "n/a"}. ${manifest.evidenceNote ?? ""}`;
        $("#benchmarkGrid").innerHTML = comparison.summary.map((row) => `
          <article class="benchmark-card">
            <h3>${escapeHtml(row.modelId)}</h3>
            <div class="benchmark-stat"><span>Scheduled</span><strong>${row.scheduled}</strong></div>
            <div class="benchmark-stat"><span>Finished</span><strong>${row.finished}</strong></div>
            <div class="benchmark-stat"><span>First-attempt pass</span><strong>${row.firstAttemptPasses ?? row.passed}</strong></div>
            <div class="benchmark-stat"><span>Final pass</span><strong>${row.finalPasses ?? row.passed}</strong></div>
            <div class="benchmark-stat"><span>Failed</span><strong>${row.failed}</strong></div>
            <div class="benchmark-stat"><span>Inconclusive</span><strong>${row.inconclusive}</strong></div>
            <div class="benchmark-stat"><span>Reviewer calls</span><strong>${row.reviewerCalls}</strong></div>
            <div class="benchmark-stat"><span>Reviewer tokens</span><strong>${row.reviewerTokens ?? "unknown"}</strong></div>
            <div class="benchmark-stat"><span>Reviewer latency</span><strong>${row.reviewerLatencyMs == null ? "—" : row.reviewerLatencyMs + " ms"}</strong></div>
            <div class="benchmark-stat"><span>Candidate avg latency</span><strong>${row.averageLatencyMs == null ? "—" : Math.round(row.averageLatencyMs) + " ms"}</strong></div>
          </article>`).join("");
        await refreshBenchmarks();
        break;
      }
      await new Promise((resolve) => setTimeout(resolve, 300));
    }
    if (!complete) throw new Error("Benchmark did not complete in time");
  } catch (error) {
    $("#benchmarkGrid").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  } finally {
    $("#runBenchmark").disabled = false;
  }
}

document.querySelectorAll(".nav-item").forEach((button) => button.addEventListener("click", () => {
  document.querySelectorAll(".nav-item").forEach((item) => item.classList.remove("active"));
  document.querySelectorAll(".view").forEach((view) => view.classList.remove("active"));
  button.classList.add("active");
  $(`#${button.dataset.view}View`).classList.add("active");
  if (button.dataset.view === "models") refreshModels();
  if (button.dataset.view === "benchmarks") { refreshBenchmarks(); loadDiagnostics(); }
}));
document.querySelectorAll(".preset").forEach((button) => button.addEventListener("click", () => preset(button.dataset.preset)));
$("#taskType").addEventListener("change", (event) => {
  $("#prompt").value = contractPrompts[event.target.value];
});
$("#workflowForm").addEventListener("submit", submitWorkflow);
$("#cancelButton").addEventListener("click", cancelWorkflow);
$("#exportEvidence").addEventListener("click", exportEvidence);
$("#refreshModels").addEventListener("click", refreshModels);
async function runStrategyComparison() {
  const notice = $("#benchmarkNotice");
  const grid = $("#benchmarkGrid");
  $("#runBenchmark").disabled = true;
  const btn = $("#runStrategyComparison");
  if (btn) btn.disabled = true;
  try {
    const models = await api("/api/models").then((r) => r.json());
    const enabled = models.filter((m) => m.enabled && m.local).map((m) => m.id);
    if (enabled.length < 2) throw new Error("Two enabled local models are required.");
    const taskType = $("#benchmarkTaskType").value;
    notice.textContent = "Running 4-strategy comparison (fixed A, fixed B, adaptive router, adaptive router + bounded recovery)...";
    const accepted = await api("/api/benchmarks/comparisons/strategies", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ taskType, modelIds: enabled.slice(0, 2), repetitions: 1, orchestrationMode: "SINGLE_MODEL" })
    }).then((r) => r.json());
    let comparison = null;
    for (let i = 0; i < 240; i++) {
      comparison = await api(`/api/benchmarks/comparisons/${accepted.id}`).then((r) => r.json());
      if (comparison.complete) break;
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    if (!comparison || !comparison.complete) throw new Error("Strategy comparison did not complete in time");
    const manifest = comparison.manifest || {};
    const manifestEl = $("#benchmarkManifest");
    if (manifestEl) manifestEl.textContent = `Manifest: task=${taskType}, fixed models=${enabled.slice(0,2).join(" vs ")}, strategies=fixed-baseline(A,B)+adaptive-router+adaptive-router+bounded-recovery, maxTokens=${manifest.maxTokens ?? "n/a"}, timeoutMs=${manifest.timeoutMs ?? "n/a"}, fixture=${comparison.simulated}, promptSha256=${manifest.promptSha256 ?? "n/a"}, createdAt=${manifest.createdAt ?? "n/a"}. ${manifest.evidenceNote ?? ""}`;
    notice.textContent = comparison.simulated
      ? "SIMULATED FIXTURES — 4-strategy comparison demonstrates control flow only; not model-quality evidence."
      : "4-strategy comparison complete (fixed baselines + adaptive router + bounded recovery). Small sample; not a general quality leaderboard.";
    grid.innerHTML = comparison.summary.map((row) => `
      <article class="benchmark-card">
        <h3>${escapeHtml(row.modelId)}</h3>
        <div class="benchmark-stat"><span>Strategy/model</span><strong>${escapeHtml(String(row.modelId).startsWith("adaptive-router") ? "ADAPTIVE ROUTER" : "FIXED MODEL")}</strong></div>
        <div class="benchmark-stat"><span>First-attempt pass</span><strong>${row.firstAttemptPasses ?? row.passed}</strong></div>
        <div class="benchmark-stat"><span>Final pass</span><strong>${row.finalPasses ?? row.passed}</strong></div>
        <div class="benchmark-stat"><span>Failed / Inconclusive</span><strong>${row.failed} / ${row.inconclusive}</strong></div>
        <div class="benchmark-stat"><span>Avg / Median latency</span><strong>${row.averageLatencyMs == null ? "—" : Math.round(row.averageLatencyMs)} / ${row.medianLatencyMs == null ? "—" : Math.round(row.medianLatencyMs)} ms</strong></div>
        <div class="benchmark-stat"><span>Tokens (in/out)</span><strong>${row.inputTokens ?? "—"} / ${row.outputTokens ?? "—"}</strong></div>
        <div class="benchmark-stat"><span>Reviewer overhead</span><strong>${row.reviewerCalls} calls, ${row.reviewerTokens ?? "unknown"} tokens</strong></div>
        <div class="benchmark-stat"><span>Reviewer-assisted pass</span><strong>${row.reviewerAssistedPasses}/${row.reviewerAssistedRuns}</strong></div>
        <div class="benchmark-stat"><span>Estimated cost</span><strong>${formatCost(row.estimatedCostUsd)}</strong></div>
      </article>`).join("") || `<div class="empty-state">No strategy results.</div>`;
    window.__lastStrategyComparison = comparison;
  } catch (error) {
    grid.innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  } finally {
    $("#runBenchmark").disabled = false;
    if (btn) btn.disabled = false;
  }
}

$("#runBenchmark").addEventListener("click", runBenchmark);
const stratBtn = $("#runStrategyComparison");
if (stratBtn) stratBtn.addEventListener("click", runStrategyComparison);
const exportCmp = $("#exportComparison");
if (exportCmp) exportCmp.addEventListener("click", async () => {
  const payload = window.__lastStrategyComparison || window.__lastBenchmarkComparison;
  if (!payload) { alert("Run a benchmark/strategy comparison first."); return; }
  const diagnostics = await api("/api/diagnostics").then(r=>r.json()).catch(()=>null);
  const evidence = {
    exported_at: new Date().toISOString(),
    evidence_type: "BENCHMARK_COMPARISON_EVIDENCE",
    manifest: {
      system: "GovMesh",
      mode: diagnostics?.fixtureMode ? "FIXTURE_SIMULATED" : "REAL_PROVIDER_OR_LOCAL",
      note: "Small controlled fixed-contract comparison. Fixture results are simulated. Not a general quality leaderboard."
    },
    diagnostics,
    comparison: payload
  };
  const blob = new Blob([JSON.stringify(evidence, null, 2)], { type: "application/json" });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(blob);
  const id = payload.id || (payload.comparison && payload.comparison.id) || "comparison";
  link.download = `govmesh-benchmark-${id}.json`;
  link.click();
  URL.revokeObjectURL(link.href);
});
const diagBtn = $("#refreshDiagnostics");
if (diagBtn) diagBtn.addEventListener("click", loadDiagnostics);
$("#apiToken").addEventListener("change", (event) => {
  if (event.target.value) sessionStorage.setItem("govmesh-token", event.target.value);
  else sessionStorage.removeItem("govmesh-token");
  refreshSystem();
loadDiagnostics();
});
$("#copyButton").addEventListener("click", async () => {
  await navigator.clipboard.writeText($("#codeView").innerText);
  $("#copyButton").textContent = "Copied";
  setTimeout(() => $("#copyButton").textContent = "Copy", 1200);
});

refreshSystem();



async function loadDiagnostics() {
  const grid = $("#diagnosticsGrid");
  if (!grid) return;
  try {
    const d = await api("/api/diagnostics").then((r) => r.json());
    const items = [
      ["Mode", d.fixtureMode ? "FIXTURE (simulated)" : "LIVE"],
      ["Docker enabled", String(d.dockerEnabled)],
      ["Docker available", String(d.dockerAvailable)],
      ["Java image present", String(d.javaImagePresent)],
      ["Java image", d.javaImage || "unknown"],
      ["Network isolation", d.networkIsolation ? "enabled (--network none)" : "unknown"],
      ["Execution limits", d.executionLimits || "unknown"]
    ];
    grid.innerHTML = items.map(([k,v]) => `<div class="diag-item"><span>${escapeHtml(k)}</span><strong>${escapeHtml(String(v))}</strong></div>`).join("")
      + `<div class="diag-item diag-wide"><span>Notes</span><strong>${escapeHtml(Object.entries(d.notes || {}).map(([k,v]) => `${k}: ${v}`).join(" | ") || "none")}</strong></div>`;
  } catch (error) {
    grid.innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}
