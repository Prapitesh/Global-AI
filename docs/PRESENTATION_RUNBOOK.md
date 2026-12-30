# Presentation Runbook (GovMesh)

Short answers and an exact run order for a 3-5 minute hackathon demo.

## 1. Concurrency: how many models run at once?

| Question | Answer | Where it comes from |
|---|---|---|
| Models executing **simultaneously** | **1** (one active workflow in the database; single worker loop) | `WorkflowService.work()` claims one queued workflow per 250 ms tick; `WorkflowRepository` row lock serializes claims |
| Models configured in live local demo | **2** enabled local models: `ollama` = `llama3.2:3b`, `ollama-coder` = `qwen2.5-coder:1.5b` | `/api/models` with local models installed |
| Queue capacity | **8** non-terminal workflows total, including the active one (`pendingCount` counts RECEIVED/RUNNING/ROUTED/VERIFYING/RECOVERING) | `WorkflowRepository.pendingCount()`, `WorkflowPersistenceService` capacity checks |
| Planner model | Called once before generation only in `PLAN_AND_REVIEW` mode; 256 output-token cap; prefers a model different from the generator; advisory only; error falls back to no plan; **sequential** | `WorkflowExecutionService.planTask()`, `AGENT_PLAN*` events |
| Reviewer model | Called only after an independent verifier `FAIL`, in `REVIEW_ON_FAILURE` and `PLAN_AND_REVIEW` modes, distinct from the generator, **sequential** (not parallel), skipped when no retry remains | `WorkflowExecutionService.reviewFailure()`, `RecoveryPolicy` |
| 4-strategy comparison | **4 sequential runs** on the same task: fixed A, fixed B, adaptive router, adaptive router + bounded recovery | `BenchmarkService.submitStrategy()` / `createStrategyBatch()` |
| Two-model comparison | `2 models x repetitions` sequential runs; repetitions 1-3; max 6 runs per batch | `BenchmarkService.submit()` / `createBatch()` |
| SSE event pool | 8 threads for event streaming connections only, **not** model execution | `WorkflowEventService` |

Practical rule: keep **two models**, submit **one batch at a time**, and wait for `COMPLETED` before starting the next comparison. There is no parallel model fan-out to show.

## 2. Recommended demo setup (real local mode)

```powershell
# Prerequisites
docker info
docker image ls eclipse-temurin:21-jdk   # pull if missing: docker pull eclipse-temurin:21-jdk
ollama list                              # needs llama3.2:3b and qwen2.5-coder:1.5b
ollama run llama3.2:3b "hi"
ollama run qwen2.5-coder:1.5b "hi"

# Build once (from repo root)
mvn -DskipTests package

# Start real live mode on a clean port with H2 for the demo database
java -jar target\global-ai-0.1.0.jar --spring.profiles.active=live --server.port=8092 `
  "--spring.datasource.url=jdbc:h2:mem:govmesh;MODE=PostgreSQL;DB_CLOSE_DELAY=-1" `
  --spring.datasource.driver-class-name=org.h2.Driver --spring.datasource.username=sa --spring.datasource.password= `
  --govmesh.fixture=false --govmesh.docker=true `
  --govmesh.ollama.model=llama3.2:3b --govmesh.ollama.coder-model=qwen2.5-coder:1.5b --govmesh.worker-enabled=true
```

Open `http://localhost:8092/` and confirm in **Benchmarks -> Diagnostics**: fixture false, Docker enabled/available true, image present true.

## 3. Best presentation run (two-track, honest)

### Track A - real local live mode (record this first; it is the "actual working" proof)

1. **Diagnostics**: show `LIVE`, `fixture=false`, Docker available, image present.
2. **Normal pass** preset (`JAVA_SECOND_LARGEST`, single-model, max 2 attempts): wait for `PASS` / `COMPLETED`; show routing decision, generated Java source, artifact SHA-256, latency/tokens.
3. **Export JSON** and briefly show the exported bundle (workflow id, attempts, verification, hashes, manifest, diagnostics).
4. Optional real 3-agent flow: preset **3-agent flow** (`PLAN_AND_REVIEW`, `JAVA_SECOND_LARGEST`, 2 attempts). In real mode the planner calls a real model (plan appears in agent calls + `AGENT_PLAN` trace event); the reviewer only runs if the real verifier returns `FAIL` and an attempt remains. Do not force a fake failure in real mode.
5. **Real Proof** tab: show the recorded real local run (`COMPLETED` / verifier `PASS`, `simulated=false`, Docker available), the 4-strategy table, and the 6-contract table with the negative recovery result. Download a raw bundle to show provenance.
6. Optional if time: **Run 4-strategy comparison** on `JAVA_ARRAY_SUM` (4 sequential runs, ~1-2 min with these small models). If it is too slow for a single take, show the saved `real-evidence-strategy.json` instead.
7. State the real small-sample result honestly:
   - 4-strategy (1 task x 1 rep): router 1/1 (8448 ms), router+review 1/1 (6131 ms, 0 reviewer calls), llama3.2 0/1 (33416 ms), qwen2.5-coder 1/1 (7135 ms).
   - 6-task (1 rep): qwen2.5-coder 3/6 in both `SINGLE_MODEL` and `REVIEW_ON_FAILURE`; llama3.2 0/6; no recovery lift observed; reviewer added latency.
   - If the 3-repetition run file (`real-evidence-6tasks-3reps.json`) is present, quote its numbers instead and say it is 3 repetitions on the same fixed self-authored contracts.

### Track B - public simulated demo (tokenless; use for state-machine/guardrail theater)

Open https://govmesh-ai-frontend.vercel.app/ (or https://govmesh-ai-backend.onrender.com/). No bearer token is needed. Free Render has no Ollama/Docker, so this backend runs `render-demo` with `govmesh.fixture=true`.

1. **Mode banner** at the top of the page: *"This instance is running the simulated public fixture demo"* — point at it first so nobody mistakes fixture runs for real model output.
2. **3-agent flow** preset -> `PLANNER` call (plan text in details), attempt 1 fixture `FAIL`, `REVIEWER` call by a distinct model, attempt 2 `PASS`, `COMPLETED`; trace shows `AGENT_PLAN_STARTED`, `AGENT_PLAN`, `AGENT_REVIEW*`. Say clearly: *"controlled fixture run to demonstrate the 3-agent control flow; not evidence of real model recovery."*
3. **Budget guard** preset -> `PARTIAL` before provider call.
4. **Real Proof** tab -> recorded real local Ollama + Docker evidence (`simulated=false`), 4-strategy table, 6-contract honest table (no recovery lift), labeled simulated proofs, environment, raw bundle downloads. This is the "what actually happened in real mode" panel.
5. **Architecture** tab -> flow diagram, six role/authority cards (router, planner, generator, Docker verifier, reviewer, evidence store), guardrails, scale/commercial path.
6. **Run 4-strategy comparison** (Benchmarks) -> instant fixture rows; label `SIMULATED FIXTURES` (control flow only).
7. **Diagnostics** -> `FIXTURE (simulated)` and the evidence-boundary note.

Do **not** present Track B numbers as model-quality results. Do **not** use the `FAULT_FIRST` preset in real mode as if it were a real failure.

## 4. Exact settings for a clean take

- Use only **two** local models: `qwen2.5-coder:1.5b` (usually the stronger coder) and `llama3.2:3b` (other model/reviewer).
- One batch at a time; never click Run comparison twice while a batch is incomplete (queue capacity is 8 total).
- Use **Normal pass** (JAVA_SECOND_LARGEST) for the real "happy path"; use **4-strategy comparison** on `JAVA_ARRAY_SUM` if you need a short multi-strategy visual.
- Cut waiting seconds with jump cuts and caption "sped up"; keep the raw exported JSON as proof.
- Close secrets/logs first; never show API tokens, DB passwords, or `.env` files. Public simulated demo needs no token.
- Keep the final video 3-5 minutes; show evidence JSON filenames on screen for every number you mention.

## 5. Narrative for the perspective

1. **Problem**: "AI code generation is cheap. Trusting it is expensive." Teams have no policy-aware way to route, verify, bound recovery, and prove what happened.
2. **Perspective**: deterministic AI control plane, not another chat box - models propose, the Docker verifier decides, recovery is bounded, and every decision is auditable.
3. **Orchestration**: optional planner agent (different model, 256-token cap, advisory) -> generator -> isolated verifier -> distinct reviewer only after verified failure and only if a retry remains. Three modes: `SINGLE_MODEL`, `REVIEW_ON_FAILURE`, `PLAN_AND_REVIEW`.
4. **Real proof**: recorded real local run passes independent tests (`simulated=false`); Real Proof tab replays it from checked-in JSON, including the 4-strategy comparison and the 6-contract run.
5. **Recovery/guardrails**: real 6-task sample showed no reviewer-assisted recovery lift yet - reported as-is; controlled fixture demonstrates the recovery state machine; budget guard stops before provider calls.
6. **Scale/commercial**: beachhead is platform/AI-infra teams in regulated or cost-sensitive orgs; MVP is single-tenant and sequential; worker-pool/verifier-pool/managed-Postgres path is documented as roadmap, not claimed built.
7. **Honest limits**: small fixed contracts, small samples, sequential execution, single-tenant security model, simulated public demo due to free hosting limits.
8. **Close**: "verifier is the authority, agents are advisory; every step is observable and exportable."

## 6. Likely judge questions

- **"Are the live benchmark numbers real?"** No - the public Render/Vercel demo is fixture mode and labeled `SIMULATED FIXTURE`; it proves control flow only. Real local evidence is in `real-evidence-*.json` and is replayed in the **Real Proof** tab with `simulated=false`.
- **"How many models run in parallel?"** One at a time. Queue holds 8 workflows total; a 4-strategy comparison is 4 sequential runs; two-model batches are up to 6 sequential runs.
- **"Did recovery improve pass rate?"** Not in the current small sample: qwen2.5-coder 3/6 both modes, llama3.2 0/6 both modes (1 rep). Recovery is bounded and implemented; real lift is unproven. (If `real-evidence-6tasks-3reps.json` is present, quote its numbers from the Real Proof tab instead.)
- **"What makes this multi-agent rather than one model?"** Explicit role separation with different authority: a bounded planner (prefers a different model), a generator, a tool verifier that alone decides pass/fail, and a distinct reviewer that only runs after verified failure with a retry remaining. Agent calls are persisted separately and bounded by one shared token/deadline budget.
- **"Does it scale?"** Today it is intentionally sequential (one active workflow, 2 local models, queue 8) because local GPU/Docker safety comes first. The concurrency predicate is isolated in the persistence layer (`activeCount()==0`), so a lease-based worker pool with per-model caps is a localized next step; see `docs/SCALE_AND_COMMERCIAL.md` for the honest roadmap.
- **"Why no token now?"** Only the fixture-only `render-demo` profile enables `govmesh.public-demo`; startup fails unless fixture mode, `allow-unauthenticated-remote=true`, and `require-auth=false` all hold. The production/live profile still requires bearer auth (verified 401 without token).
