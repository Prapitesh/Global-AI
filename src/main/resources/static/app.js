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

const STRATEGY_LABELS = {
  "adaptive-router (single-model)": "Adaptive router (single model)",
  "adaptive-router (review-on-failure)": "Adaptive router + bounded recovery",
  "adaptive-router": "Adaptive router"
};

function authHeaders(extra = {}) {
  const input = $("#apiToken");
  const token = sessionStorage.getItem("govmesh-token") || (input ? input.value.trim() : "");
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
    if (response.status === 429) {
      message = "Rate limit reached. Wait a minute and try again.";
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

function formatMs(value) {
  if (value == null || Number.isNaN(Number(value))) return "-";
  return `${Math.round(Number(value))} ms`;
}

function statusClass(status) {
  return ["COMPLETED", "PASS"].includes(status) ? "good" : ["FAILED", "PARTIAL", "VERIFIER_ERROR", "FAIL"].includes(status) ? "bad" : "active";
}

function displayTask(task) {
  if (task == null) return "task";
  if (typeof task === "string") return task;
  return task.id || task.taskType || task.task || JSON.stringify(task);
}

function downloadText(filename, text, type = "application/json") {
  const blob = new Blob([text], { type });
  const link = document.createElement("a");
  link.href = URL.createObjectURL(blob);
  link.download = filename;
  link.click();
  URL.revokeObjectURL(link.href);
}

/* ---------- views ---------- */

function showView(name) {
  const target = $(`#${name}View`);
  if (!target) return;
  document.querySelectorAll(".nav-item").forEach((item) => item.classList.toggle("active", item.dataset.view === name));
  document.querySelectorAll(".view").forEach((view) => view.classList.remove("active"));
  target.classList.add("active");
  if (name === "proof") loadProof();
  if (name === "models") refreshModels();
  if (name === "benchmarks") { refreshBenchmarks(); loadDiagnostics(); }
}

/* ---------- runtime mode ---------- */

function renderMode(diagnostics, errorMessage) {
  const pill = $("#modePill");
  const banner = $("#modeBanner");
  const title = $("#bannerTitle");
  const text = $("#bannerText");
  if (!diagnostics) {
    pill.textContent = "STATUS UNAVAILABLE";
    pill.className = "mode-pill sim";
    banner.className = "mode-banner error";
    title.textContent = "Runtime status unavailable";
    text.textContent = (errorMessage || "Could not read /api/diagnostics.") + " If this is a protected live server, enter the bearer token under API access.";
    return;
  }
  if (diagnostics.fixtureMode) {
    pill.textContent = "SIMULATED FIXTURE DEMO";
    pill.className = "mode-pill sim";
    banner.className = "mode-banner simulated";
    title.textContent = "This instance is running the simulated public fixture demo";
    text.textContent = "Generation and verification on this server are deterministic fixtures (simulated = true), not model-quality evidence. "
      + "Orchestration, policy routing, budgets, durable queueing, agent handoffs, and evidence export are real. "
      + "Recorded real Ollama + Docker runs are replayed from checked-in JSON in Real Proof.";
  } else {
    pill.textContent = "LIVE / NON-FIXTURE";
    pill.className = "mode-pill live";
    banner.className = "mode-banner live";
    title.textContent = "This instance is running live, non-fixture mode";
    text.textContent = "Model calls go to configured providers" + (diagnostics.dockerEnabled
      ? ` and the Docker verifier is ${diagnostics.dockerAvailable ? "available" : "NOT available"}`
      : " while Docker verification is disabled") + " (simulated = false). Only trust runs whose evidence bundle says so.";
  }
}

async function refreshSystem() {
  let diagnostics = null;
  try {
    const body = await api("/api/health").then((r) => r.json());
    $("#systemStatus").textContent = body.status;
    diagnostics = await api("/api/diagnostics").then((r) => r.json());
    renderMode(diagnostics);
    renderDiagnostics(diagnostics);
  } catch (error) {
    $("#systemStatus").textContent = "Access required";
    renderMode(null, error.message);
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
      const avg = profile.completed ? Math.round(profile.latency_ms / profile.completed) : "&mdash;";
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
        <td><span class="confidence-pill ${escapeHtml(confidence.toLowerCase())}">${escapeHtml(confidence)}</span><div class="small-note">${escapeHtml(cold)}${profile.evidence_note ? " &middot; " + escapeHtml(profile.evidence_note) : ""}</div></td>
      </tr>`;
    }).join("") || `<tr><td colspan="8">No profile observations. Cold start: router uses neutral prior until real outcomes are observed.</td></tr>`;
  } catch (error) {
    $("#modelGrid").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
    const rows = $("#profileRows");
    if (rows) rows.innerHTML = "";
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

/* ---------- workflow console ---------- */

function preset(type) {
  const prompt = $("#prompt");
  const set = (selector, value) => { $(selector).value = value; };
  if (type === "normal") {
    set("#taskType", "JAVA_SECOND_LARGEST");
    prompt.value = contractPrompts.JAVA_SECOND_LARGEST;
    set("#privacyMode", "ANY"); set("#maxTokens", "5000"); set("#maxAttempts", "2"); set("#timeoutMs", "20000");
    set("#orchestrationMode", "SINGLE_MODEL");
  } else if (type === "agents") {
    set("#taskType", "JAVA_SECOND_LARGEST");
    prompt.value = "FAULT_FIRST: Plan the fix, implement the second-largest contract, and recover after one verified failure.";
    set("#privacyMode", "ANY"); set("#maxTokens", "5000"); set("#maxAttempts", "2"); set("#timeoutMs", "20000");
    set("#orchestrationMode", "PLAN_AND_REVIEW");
  } else if (type === "recovery") {
    set("#taskType", "JAVA_SECOND_LARGEST");
    prompt.value = "FAULT_FIRST: Find the second-largest distinct integer and recover after one independent verification failure.";
    set("#privacyMode", "ANY"); set("#maxTokens", "5000"); set("#maxAttempts", "2"); set("#timeoutMs", "20000");
    set("#orchestrationMode", "REVIEW_ON_FAILURE");
  } else if (type === "budget") {
    set("#taskType", "JAVA_SECOND_LARGEST");
    prompt.value = "tiny budget guard scenario";
    set("#privacyMode", "ANY"); set("#maxTokens", "100"); set("#maxAttempts", "1"); set("#timeoutMs", "20000");
    set("#orchestrationMode", "SINGLE_MODEL");
  } else if (type === "offline") {
    prompt.value = "Offline-only Java array sum with no cloud fallback.";
    set("#taskType", "JAVA_ARRAY_SUM"); set("#privacyMode", "OFFLINE");
    set("#maxTokens", "5000"); set("#maxAttempts", "1"); set("#timeoutMs", "20000");
    set("#orchestrationMode", "SINGLE_MODEL");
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
    $("#statusMetric").textContent = "QUEUED";
    $("#statusMetric").className = "active";
    $("#tokensMetric").textContent = `- / ${body.maxTokens}`;
    $("#attemptsMetric").textContent = "0";
    $("#evidenceMetric").textContent = "PENDING";
    $("#codeView").innerHTML = "<code>Waiting for candidate...</code>";
    $("#copyButton").disabled = true;
    $("#agentCalls").innerHTML = "";
    $("#evidenceList").innerHTML = "<div><dt>Outcome</dt><dd>PENDING</dd></div>";
    $("#timeline").innerHTML = `<div class="empty-state">Workflow accepted. Connecting to the evidence stream&hellip;</div>`;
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

function renderAgentCalls(agentCalls) {
  if (!agentCalls.length) {
    $("#agentCalls").innerHTML = `<div class="agent-call">No planner or reviewer agent calls for this workflow. Single-model runs skip both.</div>`;
    return;
  }
  $("#agentCalls").innerHTML = agentCalls.map((call) => `
    <div class="agent-call">
      <div class="agent-call-head">
        <span><strong>${escapeHtml(call.role)}</strong> &middot; ${escapeHtml(call.model_id)} &middot; ${escapeHtml(call.status)}</span>
        <span>${call.tokens == null ? "usage unknown" : call.tokens + " tokens"}${call.latency_ms == null ? "" : " &middot; " + call.latency_ms + " ms"}</span>
      </div>
      ${call.details ? `<div class="agent-call-detail">${escapeHtml(call.details)}</div>` : ""}
    </div>`).join("");
}

function renderWorkflow(status) {
  $("#statusMetric").textContent = status.status;
  $("#statusMetric").className = statusClass(status.status);
  $("#tokensMetric").textContent = `${status.budget?.consumed ?? 0} / ${status.budget?.max_tokens ?? 0}`;
  $("#attemptsMetric").textContent = status.attempts?.length ?? 0;
  const verification = status.verification?.length ? status.verification[status.verification.length - 1] : null;
  $("#evidenceMetric").textContent = verification?.outcome ?? "PENDING";
  $("#evidenceMetric").className = statusClass(verification?.outcome || "PENDING");
  $("#modePill").textContent = status.simulated ? "SIMULATED FIXTURE" : "LIVE PROVIDER";
  $("#modePill").className = status.simulated ? "mode-pill sim" : "mode-pill live";

  const attempts = status.attempts || [];
  const latestAttempt = attempts.length ? attempts[attempts.length - 1] : null;
  if (latestAttempt?.candidate) {
    $("#codeView").innerHTML = `<code>${escapeHtml(latestAttempt.candidate)}</code>`;
    $("#copyButton").disabled = false;
  }
  $("#evidenceList").innerHTML = `
    <div><dt>Outcome</dt><dd>${escapeHtml(verification?.outcome || "PENDING")}</dd></div>
    <div><dt>SHA-256</dt><dd>${escapeHtml(latestAttempt?.artifact_sha256 || "-")}</dd></div>
    <div><dt>Token usage</dt><dd>${latestAttempt?.used_tokens ?? "unknown"}</dd></div>
    <div><dt>Latency</dt><dd>${latestAttempt?.latency_ms == null ? "-" : latestAttempt.latency_ms + " ms"}</dd></div>
    <div><dt>Verification</dt><dd>${escapeHtml(verification?.evidence || "waiting for verifier")}</dd></div>`;
  renderAgentCalls(status.agent_calls || []);

  if (["COMPLETED", "FAILED", "PARTIAL", "CANCELLED", "INTERRUPTED"].includes(status.status)) {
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
    downloadText(`govmesh-evidence-${activeWorkflow}.json`, JSON.stringify(evidence, null, 2));
  } catch (error) {
    $("#timeline").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

/* ---------- real evidence replay ---------- */

function proofKv(label, value) {
  return `<div class="proof-kv"><span>${escapeHtml(label)}</span><strong>${value}</strong></div>`;
}

function renderProofWorkflow(w) {
  if (!w) { $("#proofWorkflow").innerHTML = `<div class="empty-state">No recorded workflow evidence.</div>`; return; }
  const diag = w.diagnostics || {};
  $("#proofWorkflow").innerHTML = `
    <div class="proof-hero">
      <div class="proof-hero-badge ${w.simulated ? "sim" : "real"}">${w.simulated ? "SIMULATED" : "REAL NON-FIXTURE RUN"}</div>
      <div class="proof-hero-main">
        <h3>${escapeHtml(w.status)} / verifier ${escapeHtml(w.verification_outcome)}</h3>
        <p><strong>${escapeHtml(w.model_id)}</strong> generated a candidate; the isolated Docker verifier returned <strong>${escapeHtml(w.verification_outcome)}</strong>. Recorded ${escapeHtml(w.exported_at || "at an unknown time")}.</p>
      </div>
      <div class="proof-hero-stats">
        <div><span>Latency</span><strong>${w.latency_ms == null ? "-" : w.latency_ms + " ms"}</strong></div>
        <div><span>Tokens</span><strong>${w.used_tokens ?? "unknown"}</strong></div>
        <div><span>Attempts</span><strong>${w.attempt_count}</strong></div>
        <div><span>Fixture mode</span><strong>${diag.fixture_mode ? "yes" : "no"}</strong></div>
      </div>
    </div>
    <div class="proof-kv-grid">
      ${proofKv("Workflow", `<code>${escapeHtml(w.workflow_id || "-")}</code>`)}
      ${proofKv("Model", escapeHtml(w.model_id || "-"))}
      ${proofKv("Docker available", diag.docker_available ? "true" : "false")}
      ${proofKv("Java image", `${escapeHtml(diag.java_image || "-")} ${diag.java_image_present ? "(present)" : "(missing)"}`)}
      ${proofKv("Network isolation", diag.network_isolation ? "true (--network none)" : "false")}
      ${proofKv("Manifest mode", escapeHtml(w.manifest_mode || "-"))}
      ${proofKv("Verification evidence", escapeHtml(w.verification_evidence || "-"))}
    </div>
    <div class="proof-hash"><span>Artifact SHA-256</span><code>${escapeHtml(w.artifact_sha256 || "-")}</code></div>
    <pre class="code-view compact"><code>${escapeHtml(w.candidate || "")}</code></pre>
    <p class="small-note">Source: <code>${escapeHtml(w.source_file)}</code>. ${escapeHtml(w.manifest_note || "")}</p>`;
}

function renderProofPlanReview(w) {
  const head = $("#proofPlanHead");
  const container = $("#proofPlanReview");
  if (!head || !container) return;
  if (!w) {
    head.hidden = true;
    container.innerHTML = "";
    return;
  }
  head.hidden = false;
  const diag = w.diagnostics || {};
  const planner = w.planner || {};
  const agents = (w.agent_calls || []).map((call) =>
    `<span class="pill">${escapeHtml(call.role)} &middot; ${escapeHtml(call.model_id)} &middot; ${escapeHtml(call.status)}${call.tokens == null ? "" : " &middot; " + call.tokens + " tokens"}${call.latency_ms == null ? "" : " &middot; " + call.latency_ms + " ms"}</span>`).join("");
  const planText = (planner.details || "").replace(/^plan=/, "");
  container.innerHTML = `
    <div class="proof-hero accent">
      <div class="proof-hero-badge real">${w.simulated ? "SIMULATED" : "REAL NON-FIXTURE RUN"}</div>
      <div class="proof-hero-main">
        <h3>${escapeHtml(w.status)} / verifier ${escapeHtml(w.verification_outcome)}</h3>
        <p>Planner model <strong>${escapeHtml(planner.model_id || "-")}</strong> wrote an advisory plan (${planner.tokens ?? "?"} tokens, ${planner.latency_ms == null ? "?" : planner.latency_ms + " ms"}); the generator proposed candidates and the isolated Docker verifier returned <strong>${escapeHtml(w.verification_outcome)}</strong> after ${w.attempt_count} attempt(s). Recorded ${escapeHtml(w.exported_at || "at an unknown time")}.</p>
      </div>
      <div class="proof-hero-stats">
        <div><span>Final attempt</span><strong>${w.latency_ms == null ? "-" : w.latency_ms + " ms"}</strong></div>
        <div><span>Attempt tokens</span><strong>${w.used_tokens ?? "unknown"}</strong></div>
        <div><span>Attempts</span><strong>${w.attempt_count}</strong></div>
        <div><span>Reviewer calls</span><strong>${w.reviewer_calls ?? 0}</strong></div>
      </div>
    </div>
    <div class="proof-kv-grid">
      ${proofKv("Workflow", `<code>${escapeHtml(w.workflow_id || "-")}</code>`)}
      ${proofKv("First generator model", escapeHtml(w.model_id || "-"))}
      ${proofKv("Final generator model", escapeHtml(w.final_attempt_model_id || "-"))}
      ${proofKv("Docker available", diag.docker_available ? "true" : "false")}
      ${proofKv("Fixture mode", diag.fixture_mode ? "yes" : "no")}
      ${proofKv("Network isolation", diag.network_isolation ? "true (--network none)" : "false")}
    </div>
    ${planText ? `<div class="plan-box"><span>Planner artifact (advisory only; stored in agent call details)</span><p>${escapeHtml(planText)}</p></div>` : ""}
    <div class="pill-row"><strong>Agent calls:</strong> ${agents || `<span class="pill">none recorded</span>`}</div>
    <div class="proof-hash"><span>Final artifact SHA-256</span><code>${escapeHtml(w.artifact_sha256 || "-")}</code></div>
    <p class="small-note">Source: <code>${escapeHtml(w.source_file)}</code>. ${escapeHtml(w.manifest_note || "")}</p>`;
}

function renderProofStrategy(s) {
  if (!s) { $("#proofStrategy").innerHTML = `<div class="empty-state">No recorded strategy evidence.</div>`; return; }
  const rows = s.rows || [];
  $("#proofStrategy").innerHTML = `
    <p class="muted-line">${escapeHtml(s.note || "")} Recorded ${escapeHtml(s.exported_at || "n/a")} &middot; task contract <code>${escapeHtml(s.task_type || "-")}</code> &middot; ${s.repetitions} repetition(s) &middot; fixture=${String(!!s.simulated)}.</p>
    <div class="table-wrap"><table>
      <thead><tr><th>Strategy</th><th>First-attempt pass</th><th>Final pass</th><th>Failed</th><th>Avg latency</th><th>Reviewer calls</th><th>Reviewer-assisted pass</th></tr></thead>
      <tbody>${rows.map((row) => `
        <tr>
          <td><strong>${escapeHtml(STRATEGY_LABELS[row.modelId] || row.modelId)}</strong><div class="small-note">${escapeHtml(row.modelId)}</div></td>
          <td>${row.firstAttemptPasses ?? row.passed} / ${row.scheduled}</td>
          <td>${row.finalPasses ?? row.passed} / ${row.scheduled}</td>
          <td>${row.failed}</td>
          <td>${row.reviewerCalls === 0 && (row.modelId || "").includes("review-on-failure") ? formatMs(row.averageLatencyMs) + " (no reviewer call)" : formatMs(row.averageLatencyMs)}</td>
          <td>${row.reviewerCalls}</td>
          <td>${row.reviewerAssistedPasses ?? 0} / ${row.reviewerAssistedRuns ?? 0}</td>
        </tr>`).join("")}
      </tbody>
    </table></div>
    <p class="small-note">Source: <code>${escapeHtml(s.source_file)}</code>. ${escapeHtml(s.manifest_note || "")}</p>`;
}

function renderProofSixTasks(six) {
  if (!six) { $("#proofSixTasks").innerHTML = `<div class="empty-state">No recorded multi-task evidence.</div>`; return; }
  const rows = six.aggregates || [];
  const tasks = Array.isArray(six.tasks) ? six.tasks : [];
  const modes = Array.isArray(six.modes) ? six.modes : [];
  const callout = six.negative_recovery_result
    ? `<div class="callout warn"><strong>Reported as-is:</strong> ${six.total_reviewer_assisted_passes}/${six.total_reviewer_assisted_runs} reviewer-assisted recovery passes in this sample. Bounded recovery added reviewer latency without a verified recovery win here; we do not claim recovery lift.</div>`
    : `<div class="callout"><strong>Reviewer-assisted recovery:</strong> ${six.total_reviewer_assisted_passes}/${six.total_reviewer_assisted_runs} passes in this sample. Small self-authored sample; not a general model-quality claim.</div>`;
  const taskPills = tasks.map((task) => `<span class="pill">${escapeHtml(displayTask(task))}</span>`).join("");
  const modePills = modes.map((mode) => `<span class="pill">${escapeHtml(mode)}</span>`).join("");
  $("#proofSixTasks").innerHTML = `
    <p class="muted-line">${escapeHtml(six.note || "")}</p>
    ${callout}
    <div class="proof-meta">
      <div><span>Source</span><code>${escapeHtml(six.source_file)}</code></div>
      <div><span>Repetitions</span><strong>${six.repetitions ?? 1}</strong></div>
      <div><span>Complete</span><strong>${six.complete ? "yes" : "no"}</strong></div>
      <div><span>Tasks</span><strong>${tasks.length || (six.tasks === undefined ? "-" : tasks.length)}</strong></div>
    </div>
    <div class="pill-row"><strong>Tasks:</strong> ${taskPills || `<span class="pill">${escapeHtml(String(six.tasks ?? "-"))}</span>`}</div>
    <div class="pill-row"><strong>Modes:</strong> ${modePills || "-"}</div>
    <div class="table-wrap"><table>
      <thead><tr><th>Model</th><th>Mode</th><th>Scheduled</th><th>Passed</th><th>Failed</th><th>Inconclusive</th><th>Pass rate (Wilson 95%)</th><th>Median latency</th><th>Reviewer calls</th><th>Reviewer-assisted pass</th></tr></thead>
      <tbody>${rows.map((row) => {
        const rate = row.pass_rate == null ? "-" : `${(row.pass_rate * 100).toFixed(1)}%`;
        const wilson = row.wilson95_low == null ? "" : ` [${(row.wilson95_low * 100).toFixed(0)}%, ${(row.wilson95_high * 100).toFixed(0)}%]`;
        return `<tr>
          <td><strong>${escapeHtml(row.model_id)}</strong>${row.model_name ? `<div class="small-note">${escapeHtml(row.model_name)}</div>` : ""}</td>
          <td>${escapeHtml(row.mode)}</td>
          <td>${row.scheduled}</td>
          <td>${row.passed}</td>
          <td>${row.failed}</td>
          <td>${row.inconclusive}</td>
          <td>${row.passed}/${row.scheduled} (${rate})${wilson}</td>
          <td>${formatMs(row.latency_median_ms)}</td>
          <td>${row.reviewer_calls}</td>
          <td>${row.reviewer_assisted_passes}/${row.reviewer_assisted_runs}</td>
        </tr>`;
      }).join("")}
      </tbody>
    </table></div>`;
}

function renderProofSimulated(proofs) {
  if (!proofs || !proofs.length) { $("#proofSimulated").innerHTML = `<div class="empty-state">No labeled simulated proofs.</div>`; return; }
  $("#proofSimulated").innerHTML = proofs.map((proof) => {
    const outcomes = (proof.verification_outcomes || []).join(" &rarr; ") || "-";
    const calls = (proof.agent_calls || []).length
      ? `<ul class="mini-list">${proof.agent_calls.map((call) => `<li><code>${escapeHtml(call)}</code></li>`).join("")}</ul>`
      : "";
    return `<article class="sim-proof">
      <div class="sim-proof-head"><span class="sim-badge">${proof.simulated ? "SIMULATED FIXTURE PROOF" : "EVIDENCE"}</span><code>${escapeHtml(proof.source_file)}</code></div>
      <h3>${escapeHtml(proof.title)}</h3>
      <div class="proof-kv-grid compact">
        ${proofKv("Status", escapeHtml(proof.status || "-"))}
        ${proofKv("Attempts", String(proof.attempts ?? "-"))}
        ${proofKv("Verification", outcomes)}
      </div>
      ${calls}
      <p class="small-note">${escapeHtml(proof.purpose ? proof.purpose + " " : "")}${escapeHtml(proof.note || "")}</p>
    </article>`;
  }).join("");
}

function renderProofEnvironment(env) {
  if (!env) { $("#proofEnvironment").innerHTML = `<div class="empty-state">No environment manifest.</div>`; return; }
  const models = (env.models || []).map((model) => `<span class="pill">${escapeHtml(model.name)} <em>${escapeHtml(model.role || "")}</em></span>`).join("");
  const images = Object.entries(env.images || {}).map(([name, digest]) => `<li><code>${escapeHtml(name)}</code> <span class="small-note">${escapeHtml(String(digest).slice(0, 19))}...</span></li>`).join("");
  const notes = (env.notes || []).map((note) => `<li>${escapeHtml(note)}</li>`).join("");
  $("#proofEnvironment").innerHTML = `
    <div class="proof-kv-grid">
      ${proofKv("OS", escapeHtml(env.os || "-"))}
      ${proofKv("Java", escapeHtml(env.java || "-"))}
      ${proofKv("Docker server", escapeHtml(env.docker_server || "-"))}
      ${proofKv("Ollama", escapeHtml(env.ollama_version || "-"))}
      ${proofKv("Exported at", escapeHtml(env.exported_at || "-"))}
    </div>
    <div class="pill-row"><strong>Models:</strong> ${models || "-"}</div>
    <ul class="mini-list">${images}</ul>
    <ul class="mini-list">${notes}</ul>`;
}

function renderRawLinks(files) {
  const container = $("#proofRawLinks");
  if (!container) return;
  container.innerHTML = `<span class="raw-label">Raw evidence bundles:</span>` + (files || []).map((name) =>
    `<button class="raw-link" type="button" data-file="${escapeHtml(name)}">${escapeHtml(name)}</button>`).join("");
}

async function loadProof() {
  const lead = $("#proofLead");
  if (!lead) return;
  lead.textContent = "Loading recorded evidence...";
  try {
    const data = await api("/api/evidence/real").then((r) => r.json());
    window.__realEvidence = data;
    lead.textContent = `${data.note} Replayed at ${data.generated_at}.`;
    renderProofWorkflow(data.workflow);
    renderProofPlanReview(data.plan_review);
    renderProofStrategy(data.strategy);
    renderProofSixTasks(data.six_tasks);
    renderProofSimulated(data.simulated_proofs);
    renderProofEnvironment(data.environment);
    renderRawLinks(data.raw_files);
  } catch (error) {
    lead.textContent = "Could not load recorded evidence: " + error.message;
    $("#proofWorkflow").innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

/* ---------- benchmarks ---------- */

function strategyCard(row) {
  const label = STRATEGY_LABELS[row.modelId] || row.modelId;
  const isAdaptive = String(row.modelId).startsWith("adaptive-router");
  return `
    <article class="benchmark-card">
      <h3>${escapeHtml(label)}</h3>
      <div class="benchmark-stat"><span>Kind</span><strong>${isAdaptive ? "ADAPTIVE ROUTER" : "FIXED MODEL"}</strong></div>
      <div class="benchmark-stat"><span>First-attempt pass</span><strong>${row.firstAttemptPasses ?? row.passed}</strong></div>
      <div class="benchmark-stat"><span>Final pass</span><strong>${row.finalPasses ?? row.passed}</strong></div>
      <div class="benchmark-stat"><span>Failed / Inconclusive</span><strong>${row.failed} / ${row.inconclusive}</strong></div>
      <div class="benchmark-stat"><span>Avg / Median latency</span><strong>${row.averageLatencyMs == null ? "-" : Math.round(row.averageLatencyMs)} / ${row.medianLatencyMs == null ? "-" : Math.round(row.medianLatencyMs)} ms</strong></div>
      <div class="benchmark-stat"><span>Tokens (in/out)</span><strong>${row.inputTokens ?? "-"} / ${row.outputTokens ?? "-"}</strong></div>
      <div class="benchmark-stat"><span>Reviewer overhead</span><strong>${row.reviewerCalls} calls, ${row.reviewerTokens ?? "unknown"} tokens</strong></div>
      <div class="benchmark-stat"><span>Reviewer-assisted pass</span><strong>${row.reviewerAssistedPasses}/${row.reviewerAssistedRuns}</strong></div>
      <div class="benchmark-stat"><span>Estimated cost</span><strong>${formatCost(row.estimatedCostUsd)}</strong></div>
    </article>`;
}

function modelCard(row) {
  return `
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
      <div class="benchmark-stat"><span>Reviewer latency</span><strong>${row.reviewerLatencyMs == null ? "-" : row.reviewerLatencyMs + " ms"}</strong></div>
      <div class="benchmark-stat"><span>Candidate avg latency</span><strong>${row.averageLatencyMs == null ? "-" : Math.round(row.averageLatencyMs) + " ms"}</strong></div>
    </article>`;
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
          ? "SIMULATED FIXTURES - demonstrates controller flow only; it is not model-quality evidence."
          : "Live provider observations. Candidate-call latency/tokens and reviewer-call overhead are reported separately; sample size is small.";
        window.__lastBenchmarkComparison = comparison;
        const manifest = comparison.manifest || {};
        const manifestEl = $("#benchmarkManifest");
        if (manifestEl) manifestEl.textContent = `Manifest: task=${manifest.taskType ?? "n/a"}, mode=${manifest.orchestrationMode ?? "n/a"}, repetitions=${manifest.repetitions ?? "n/a"}, maxTokens=${manifest.maxTokens ?? "n/a"}, timeoutMs=${manifest.timeoutMs ?? "n/a"}, fixture=${comparison.simulated}, promptSha256=${manifest.promptSha256 ?? "n/a"}, createdAt=${manifest.createdAt ?? "n/a"}. ${manifest.evidenceNote ?? ""}`;
        $("#benchmarkGrid").innerHTML = (comparison.summary || []).map(modelCard).join("") || `<div class="empty-state">No comparison rows.</div>`;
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
    if (manifestEl) manifestEl.textContent = `Manifest: task=${taskType}, fixed models=${enabled.slice(0, 2).join(" vs ")}, strategies=fixed-baseline(A,B)+adaptive-router+adaptive-router+bounded-recovery, maxTokens=${manifest.maxTokens ?? "n/a"}, timeoutMs=${manifest.timeoutMs ?? "n/a"}, fixture=${comparison.simulated}, promptSha256=${manifest.promptSha256 ?? "n/a"}, createdAt=${manifest.createdAt ?? "n/a"}. ${manifest.evidenceNote ?? ""}`;
    notice.textContent = comparison.simulated
      ? "SIMULATED FIXTURES - 4-strategy comparison demonstrates control flow only; not model-quality evidence."
      : "4-strategy comparison complete (fixed baselines + adaptive router + bounded recovery). Small sample; not a general quality leaderboard.";
    grid.innerHTML = (comparison.summary || []).map(strategyCard).join("") || `<div class="empty-state">No strategy results.</div>`;
    window.__lastStrategyComparison = comparison;
  } catch (error) {
    grid.innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  } finally {
    $("#runBenchmark").disabled = false;
    if (btn) btn.disabled = false;
  }
}

/* ---------- diagnostics ---------- */

function renderDiagnostics(d) {
  const grid = $("#diagnosticsGrid");
  if (!grid || !d) return;
  const items = [
    ["Mode", d.fixtureMode ? "FIXTURE (simulated)" : "LIVE (non-fixture)"],
    ["Docker enabled", String(d.dockerEnabled)],
    ["Docker available", String(d.dockerAvailable)],
    ["Java image present", String(d.javaImagePresent)],
    ["Java image", d.javaImage || "unknown"],
    ["Network isolation", d.networkIsolation ? "enabled (--network none)" : "unknown"],
    ["Execution limits", d.executionLimits || "unknown"]
  ];
  grid.innerHTML = items.map(([k, v]) => `<div class="diag-item"><span>${escapeHtml(k)}</span><strong>${escapeHtml(String(v))}</strong></div>`).join("")
    + `<div class="diag-item diag-wide"><span>Notes</span><strong>${escapeHtml(Object.entries(d.notes || {}).map(([k, v]) => `${k}: ${v}`).join(" | ") || "none")}</strong></div>`;
}

async function loadDiagnostics() {
  const grid = $("#diagnosticsGrid");
  if (!grid) return;
  try {
    const d = await api("/api/diagnostics").then((r) => r.json());
    renderDiagnostics(d);
    renderMode(d);
  } catch (error) {
    grid.innerHTML = `<div class="empty-state">${escapeHtml(error.message)}</div>`;
  }
}

/* ---------- wiring ---------- */

document.querySelectorAll(".nav-item").forEach((button) => button.addEventListener("click", () => showView(button.dataset.view)));
document.querySelectorAll(".preset").forEach((button) => button.addEventListener("click", () => preset(button.dataset.preset)));
document.querySelectorAll("[data-goto]").forEach((button) => button.addEventListener("click", () => showView(button.dataset.goto)));
$("#taskType").addEventListener("change", (event) => { $("#prompt").value = contractPrompts[event.target.value]; });
$("#workflowForm").addEventListener("submit", submitWorkflow);
$("#cancelButton").addEventListener("click", cancelWorkflow);
$("#exportEvidence").addEventListener("click", exportEvidence);
$("#refreshModels").addEventListener("click", refreshModels);
$("#runBenchmark").addEventListener("click", runBenchmark);
const stratBtn = $("#runStrategyComparison");
if (stratBtn) stratBtn.addEventListener("click", runStrategyComparison);
const exportCmp = $("#exportComparison");
if (exportCmp) exportCmp.addEventListener("click", async () => {
  const payload = window.__lastStrategyComparison || window.__lastBenchmarkComparison;
  if (!payload) { alert("Run a benchmark/strategy comparison first."); return; }
  const diagnostics = await api("/api/diagnostics").then((r) => r.json()).catch(() => null);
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
  const id = payload.id || (payload.comparison && payload.comparison.id) || "comparison";
  downloadText(`govmesh-benchmark-${id}.json`, JSON.stringify(evidence, null, 2));
});
const diagBtn = $("#refreshDiagnostics");
if (diagBtn) diagBtn.addEventListener("click", loadDiagnostics);
const proofRefresh = $("#proofRefresh");
if (proofRefresh) proofRefresh.addEventListener("click", loadProof);
const downloadProof = $("#downloadProof");
if (downloadProof) downloadProof.addEventListener("click", () => {
  if (!window.__realEvidence) { alert("Recorded evidence has not loaded yet."); return; }
  downloadText("govmesh-real-evidence-replay.json", JSON.stringify(window.__realEvidence, null, 2));
});
const rawLinks = $("#proofRawLinks");
if (rawLinks) rawLinks.addEventListener("click", async (event) => {
  const button = event.target.closest("[data-file]");
  if (!button) return;
  const file = button.dataset.file;
  try {
    const text = await api(`/api/evidence/real/files/${encodeURIComponent(file)}`).then((r) => r.text());
    downloadText(file, text);
  } catch (error) {
    alert(error.message);
  }
});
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

const savedToken = sessionStorage.getItem("govmesh-token");
if (savedToken && $("#apiToken")) $("#apiToken").value = savedToken;

refreshSystem();
