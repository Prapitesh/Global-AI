# GovMesh — Devpost Submission Draft (Zyrelyx Global AI Hackathon)

## One-line pitch
GovMesh is a deterministic AI control plane with bounded recovery: it routes coding tasks to eligible models, verifies outputs in an isolated Docker runner, and exports auditable evidence for every decision.

## Why this matters (real-world)
AI code generation is cheap to produce and expensive to trust. Teams need a policy layer that can choose the right model, enforce budgets/privacy, verify output independently, and recover safely when a candidate fails. GovMesh turns "model output" into a controlled, auditable workflow.

## What it does
- Accepts a structured coding task with policy (quality/speed/economy, offline/any, token budget, timeout, attempts).
- Routes to an eligible model using a deterministic weighted score (quality/speed/economy/reliability) with cold-start confidence markers.
- Generates code via provider adapters (local Ollama by default; OpenAI/Gemini optional and off by default).
- Verifies candidates in an isolated Docker runner (`--network none`, memory/CPU/PID limits, read-only FS, no-new-privileges).
- On failure, can invoke a **bounded reviewer agent** (different model, budgeted, capped) and retry once; verifier remains the pass/fail authority.
- Persists attempts, hashes, verification, budget/usage, agent calls, and ordered events; exports JSON evidence.

## Measured evidence (real local runs, non-fixture)
Environment: local Ollama + Docker verifier (`eclipse-temurin:21-jdk`, `--network none`) on Windows 11; models `llama3.2:3b` and `qwen2.5-coder:1.5b` (see `evidence-environment.json`).

### 4-strategy comparison (JAVA_ARRAY_SUM, 1 rep)
Source: `real-evidence-strategy.json`

| Strategy | First pass | Final pass | Failed | Avg latency | Reviewer calls |
|---|---:|---:|---:|---:|---:|
| adaptive-router (single-model) | 1 | 1 | 0 | 8448 ms | 0 |
| adaptive-router (review-on-failure) | 1 | 1 | 0 | 6131 ms | 0 |
| ollama (llama3.2:3b) | 0 | 0 | 1 | 33416 ms | 0 |
| ollama-coder (qwen2.5-coder:1.5b) | 1 | 1 | 0 | 7135 ms | 0 |

### 6-contract baseline vs bounded recovery (1 rep each, 2 models)
Source: `real-evidence-6tasks.json` (all 6 contracts: second-largest, palindrome, array-sum, balanced-delimiters, rotate-right, run-length-encode)

| Model | Mode | First pass | Final pass | Failed | Inconclusive | Median-of-medians latency |
|---|---|---:|---:|---:|---:|---:|
| ollama-coder:1.5b | SINGLE_MODEL | 3/6 | 3/6 | 3 | 0 | 9230 ms |
| ollama-coder:1.5b | REVIEW_ON_FAILURE | 3/6 | 3/6 | 3 | 0 | 22057 ms |
| llama3.2:3b | SINGLE_MODEL | 0/6 | 0/6 | 6 | 0 | 34026 ms |
| llama3.2:3b | REVIEW_ON_FAILURE | 0/6 | 0/6 | 5 | 1 | 66706 ms |

*Small sample (6 tasks x 1 rep x 2 modes). Honest result: no recovery lift observed in this run; reviewer added latency. This is useful evidence because it shows the system reports real outcomes (including non-improvement) rather than cherry-picked wins.*

## Controlled recovery proof
`evidence-controlled-recovery.json` (fixture/simulated, explicitly labeled): first attempt failed verification → reviewer called → second attempt passed independent verification → workflow `COMPLETED`. This demonstrates bounded recovery control flow; real-model recovery is workload-dependent.

## Guardrail proof
`evidence-budget-guard.json` (negative guard test): insufficient budget stops before provider call (`PARTIAL`). Labeled as guard test, not model failure.

## Architecture
1. API accepts task + idempotency key + policy.
2. Durable queue/lease claims work (Postgres/H2, Flyway V1–V7).
3. Router scores eligible models (offline/privacy/capability/budget aware; cold-start marked).
4. Provider adapter generates candidate.
5. Docker verifier runs fixed contract tests.
6. RecoveryPolicy may allow one bounded reviewer + one retry.
7. UI/JSON export exposes manifest, diagnostics, attempts, verification, hashes, events.

## Live demo and how to run
- Public simulated demo (no token required): `https://govmesh-ai-frontend.vercel.app/` (frontend) or `https://govmesh-ai-backend.onrender.com/` (Render UI). Free Render has no Ollama/Docker, so this deployment runs `live,production,render-demo` with `govmesh.fixture=true`; every run is labeled `SIMULATED DEMO` and demonstrates only the control plane/state machine/evidence export, not model quality.
- Local real run (non-fixture): set `govmesh.fixture=false`, enable Docker (`docker pull eclipse-temurin:21-jdk`), configure local Ollama models (`llama3.2:3b`, `qwen2.5-coder:1.5b`), start the app with the `live` profile, and use the dashboard/API.
```powershell
./demo.ps1
# simulated demo profile: http://localhost:8090/
```
Demo video plan + trial-run checklist (what to record as real vs simulated, pre-flight setup, acceptance checks): [DEMO_VIDEO_SCRIPT.md](DEMO_VIDEO_SCRIPT.md).
Presentation runbook (concurrency facts, ideal run order, judge Q&A): [PRESENTATION_RUNBOOK.md](PRESENTATION_RUNBOOK.md).

## Evidence artifacts
- `real-evidence-workflow.json` — real non-fixture local run (Ollama + Docker verifier, PASS).
- `real-evidence-strategy.json` — real 4-strategy comparison (small sample).
- `evidence-controlled-recovery.json` — simulated controlled recovery (labeled).
- `evidence-budget-guard.json` — budget guard negative test (labeled).
- `evidence-public-demo.json` - tokenless Render/Vercel fixture-demo deployment check (simulated; proves reachability/auth-mode/control flow only).
- `evidence-postgres-migration.json` - V1-V7 applied on postgres:17 clean schema.
- `evidence-environment.json` — environment/model/image provenance.

## Limits (honest)
- Small sample sizes; fixed project-authored contracts; not SWE-bench/general coding proof.
- Cost savings not claimed without dated pricing inputs and measured usage.
- Simulated fixture evidence is labeled and separated from real runs.
- Shared single-tenant MVP; production needs TLS, secret manager, distributed rate limits, independent security review.
- Execution is sequential: one worker claims one workflow at a time and there are no parallel model calls; the queue holds up to 8 pending items. A 4-strategy comparison is 4 sequential runs on one task; the 6-task comparison is 6 tasks x 2 modes x 2 models x repetitions.

## References / inspiration (no copied code)
- RouteLLM (Apache-2.0) — routing/baseline evaluation mindset.
- Reflexion (MIT) — bounded feedback-driven recovery inspiration.
- Piston (MIT) — isolated execution boundary inspiration.
- SWE-bench (MIT) — fixed tasks/tests/explicit outcomes.

Independent MVP. No RouteLLM/Reflexion/SWE-bench result claims, no MIT affiliation, no prior Devpost winner claim.
