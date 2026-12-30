# GovMesh — AI Control Plane (Devpost Submission Draft, Zyrelyx Global AI Hackathon)

## Tagline
**AI code generation is cheap. Trusting it is expensive.**

## One-line pitch
GovMesh is a deterministic AI control plane with bounded recovery: it routes coding tasks across models, verifies every candidate in an isolated Docker runner, recovers only through a bounded reviewer agent, and exports auditable evidence for every decision.

## Inspiration
Coding models are now good enough to produce plausible code on demand, which makes the hard problem shift from *generation* to *trust*. When a model output fails, teams need to know which model ran, under what policy and budget, what the verifier actually observed, whether a second model saw the failure, and what changed on retry. Most agent demos stop at a chat transcript; we wanted a control plane that treats probabilistic steps as untrusted proposals and makes a deterministic verifier the only authority that can declare success.

## What it does
- Accepts a structured coding task with policy: quality/speed/economy preference, offline/any privacy mode, token budget, attempt cap, and timeout.
- Persists it in a durable database queue with idempotency keys, capacity limits, and lease fencing.
- **Routes deterministically** to an eligible model using weighted quality, speed, economy, and reliability signals with cold-start markers; offline mode excludes cloud models.
- **Orchestrates bounded agents** (`SINGLE_MODEL`, `REVIEW_ON_FAILURE`, `PLAN_AND_REVIEW`):
  - an optional **planner agent** (256 output tokens, prefers a different model from the generator, advisory only, falls back cleanly on error),
  - a **generator agent** that writes the candidate under the shared token budget and deadline,
  - a **Docker verifier** that compiles and tests the candidate against a fixed contract harness in isolation (`--network none`, memory/CPU/PID caps, read-only filesystem, no-new-privileges),
  - a **reviewer agent** (distinct model, 512 output tokens, advisory only) invoked only after a verified FAIL and only when another attempt can use its feedback.
- **Recovers within bounds:** attempts, time, and tokens are shared across planner, generator, and reviewer; when the cap or budget runs out the workflow ends honestly as `FAILED`, `PARTIAL`, or `CANCELLED`.
- **Exports evidence:** manifest, diagnostics, attempts, SHA-256 artifact hashes, verification outcomes, agent calls, budget ledger, and ordered event trace.
- **Replays real proof in the live UI:** the Real Proof tab loads checked-in real local runs (Ollama + `simulated=false`) through the API, shows the 4-strategy comparison and 6-contract baseline/recovery tables, and lets judges download the raw JSON bundles.

## How we built it
- **Stack:** Java 21, Spring Boot 3.5.7, Spring JDBC (no JPA), Flyway (V1–V7), H2 for local demo/tests, PostgreSQL 17 for production-profile runs, vanilla JS/CSS dashboard served by the backend, Docker-isolated Java verifier, local Ollama models (`llama3.2:3b`, `qwen2.5-coder:1.5b`).
- **Durable control plane:** a single-row queue lock serializes enqueue/claim across instances; at most one workflow is active at a time by design (safe for local GPU and Docker); queue capacity is 8 with explicit backpressure; 5-minute claim leases fence every mutation; expired leases become `INTERRUPTED` with conservative token charging and no automatic paid-call replay.
- **Agent authority boundaries:** the router only selects models; planner and reviewer only advise; the generator only proposes; the Docker verifier alone returns PASS/FAIL. Agent calls are persisted separately (`workflow_agent_calls`, roles `PLANNER` and `REVIEWER`) and surfaced in the API, timeline, and exports.
- **Guardrails:** privacy/offline gates, shared token reservation ledger (budget stops before a provider call), deadlines, attempt caps, idempotency, request body caps, rate limits, role-based named credentials with owner scoping, and a fail-closed public-demo guard that only allows unauthenticated access when the instance is provably in fixture mode.
- **Honest evidence system:** three artifacts are kept separate — real non-fixture runs, simulated fixture proofs, and deployment environment checks. The UI banner, run pills, proof cards, and exported JSON all carry the distinction.

## Real evidence (local Ollama + Docker, non-fixture)
Environment: Windows 11, OpenJDK 21, Docker 29.8.0, Ollama 0.40.26, `eclipse-temurin:21-jdk`, models `llama3.2:3b` and `qwen2.5-coder:1.5b` (see `evidence-environment.json`).

### 4-strategy comparison (`JAVA_ARRAY_SUM`, 1 rep)
Source: `real-evidence-strategy.json`

| Strategy | First pass | Final pass | Failed | Avg latency | Reviewer calls |
|---|---:|---:|---:|---:|---:|
| Adaptive router (single model) | 1 | 1 | 0 | 8448 ms | 0 |
| Adaptive router + bounded recovery | 1 | 1 | 0 | 6131 ms | 0 |
| Fixed `ollama` (llama3.2:3b) | 0 | 0 | 1 | 33416 ms | 0 |
| Fixed `ollama-coder` (qwen2.5-coder:1.5b) | 1 | 1 | 0 | 7135 ms | 0 |

### 6-contract baseline vs bounded recovery (1 rep each, 2 models)
Source: `real-evidence-6tasks.json` (second-largest, palindrome, array-sum, balanced-delimiters, rotate-right, run-length-encode)

| Model | Mode | First pass | Final pass | Failed | Inconclusive | Median latency |
|---|---|---:|---:|---:|---:|---:|
| ollama-coder (qwen2.5-coder:1.5b) | SINGLE_MODEL | 3/6 | 3/6 | 3 | 0 | 9230 ms |
| ollama-coder (qwen2.5-coder:1.5b) | REVIEW_ON_FAILURE | 3/6 | 3/6 | 3 | 0 | 22057 ms |
| ollama (llama3.2:3b) | SINGLE_MODEL | 0/6 | 0/6 | 6 | 0 | 34026 ms |
| ollama (llama3.2:3b) | REVIEW_ON_FAILURE | 0/6 | 0/6 | 5 | 1 | 66706 ms |

**Honest result:** no reviewer-assisted recovery pass was observed in this run, and the reviewer added latency. We report it as-is: the system records non-improvement instead of cherry-picking wins, and the UI's Real Proof tab keeps the negative result visible.

### Controlled flow and guardrail proofs (simulated, clearly labeled)
- `evidence-controlled-recovery.json` — fixture: first attempt fails verification → reviewer agent is called → retry passes verification. Demonstrates bounded recovery control flow, not real-model recovery.
- `evidence-budget-guard.json` — insufficient token budget yields `PARTIAL` before any provider call.
- `evidence-public-demo.json` — tokenless Render + Vercel fixture demo reachability, auth mode, and simulated workflow/comparison checks.

## Challenges we ran into
- **Keeping the public demo honest.** Free Render cannot run Ollama or Docker. We made the public deployment a fixture-only control-plane demo with fail-closed auth relaxation, labeled every run `SIMULATED FIXTURE`, and added a read-only Real Proof replay so judges can inspect the real local runs in the same UI without pretending Render executed them.
- **Making budgets truly shared.** Planner, generator, and reviewer all reserve and reconcile against one token ledger; a planner or reviewer failure charges the reservation conservatively rather than pretending usage is zero.
- **Durable execution without long transactions.** Model calls and Docker runs happen outside database transactions; short transactional methods handle state, lease checks, and evidence writes.
- **Verifier integrity.** No host fallback, fixed harnesses, SHA-256 of the exact candidate stored with the attempt, one verification per attempt, and explicit non-pass outcomes (`UNKNOWN`, `VERIFIER_ERROR`) that never masquerade as success.

## What we learned
- A verifier that can say "no" is the feature; routing and recovery only become trustworthy around it.
- Bounded recovery can be a net negative on small workloads — measuring and showing that builds more credibility than hiding it.
- Sequential execution is a reasonable first constraint for local models; isolating the concurrency policy in the persistence layer makes a future worker pool a localized change.
- Evidence provenance is a product feature: labels, manifests, and raw bundles make claims checkable.

## What's next
- **Scale:** lease-based worker pools (`activeCount() < workerSlots` with per-model caps), verifier pools with language images and artifact-hash caching, managed PostgreSQL, external rate limiting, SSO/RBAC, object-storage evidence retention, SIEM export. None of this is claimed as built; details are in `docs/SCALE_AND_COMMERCIAL.md`.
- **Evidence:** larger held-out task packs beyond six self-authored Java contracts, repeated batches, and statistical comparison against fixed baselines with dated pricing.
- **Product:** CI integration (GitHub App / check run) that submits a task, waits for verified evidence, and attaches the bundle to a pull request.

## Built with
Java 21, Spring Boot 3.5.7, Spring JDBC, Flyway, H2, PostgreSQL 17, Docker, Ollama (`llama3.2:3b`, `qwen2.5-coder:1.5b`), vanilla JavaScript/CSS/HTML, Maven, Render, Vercel, PowerShell evaluation scripts.

## Try it
- Public simulated demo (no token required): https://govmesh-ai-frontend.vercel.app/ (or https://govmesh-ai-backend.onrender.com/). Free Render cold start may take ~50 seconds.
- What to click: **Console** → preset **3-agent flow** → **Execute workflow** for the planner → generator → verifier → reviewer trace; **Real Proof** for recorded real Ollama + Docker evidence; **Architecture** for the control-plane diagram and authority matrix; **Benchmarks** for the two-model and 4-strategy comparisons (labeled simulated on the public instance).
- Local real run: local Ollama models + Docker (`eclipse-temurin:21-jdk`), `live` profile, `govmesh.fixture=false`; demo profile: `./demo.ps1` → http://localhost:8090/.
- Docs: [ARCHITECTURE.md](ARCHITECTURE.md), [SCALE_AND_COMMERCIAL.md](SCALE_AND_COMMERCIAL.md), [PRESENTATION_RUNBOOK.md](PRESENTATION_RUNBOOK.md), [DEMO_VIDEO_SCRIPT.md](DEMO_VIDEO_SCRIPT.md), [SUBMISSION_CHECKLIST.md](SUBMISSION_CHECKLIST.md).

## Submission checklist (Zyrelyx/Devpost)
- [x] Working build & live deployment: public Render/Vercel fixture demo (tokenless, labeled simulated) + local real non-fixture mode instructions.
- [x] Source code / repository access: https://github.com/Prapitesh/Global-AI
- [ ] Technical walkthrough video: record and upload (see `DEMO_VIDEO_SCRIPT.md`).
- [x] Architecture & setup summary: `README.md`, `ARCHITECTURE.md`, `SCALE_AND_COMMERCIAL.md`, this document.
- [ ] Publish Devpost submission before **Dec 31, 2026 8:45 PM IST** with repo, live link, video, and this write-up.

## Evidence artifacts in the repo
- `real-evidence-workflow.json` — real non-fixture local run (Ollama + Docker verifier, PASS).
- `real-evidence-strategy.json` — real 4-strategy comparison (small sample).
- `real-evidence-6tasks.json` — real 6-contract baseline vs recovery, 1 rep.
- `real-evidence-6tasks-3reps.json` — 6-contract run with 3 reps (included when complete; sequential execution).
- `evidence-controlled-recovery.json`, `evidence-budget-guard.json` — simulated control-flow/guard proofs (labeled).
- `evidence-public-demo.json` — tokenless Render/Vercel fixture-demo deployment check.
- `evidence-postgres-migration.json` — Flyway V1–V7 applied on PostgreSQL 17.
- `evidence-environment.json` — tool/model/image provenance.

## Limits (honest)
- Small sample sizes; fixed self-authored contracts; not SWE-bench or a general coding benchmark.
- No recovery lift observed in the recorded 6-task run; cost savings are not claimed and cost fields stay unknown unless dated pricing is configured.
- Simulated fixture evidence is labeled and separated from real runs; Render executes fixtures only.
- Single-tenant MVP security model: no SSO/OIDC, no full tenant isolation, no distributed rate limiter, no independent audit.
- Sequential execution: one worker claims one workflow at a time; no parallel model calls; queue capacity 8.
- Single text modality (Java coding tasks); no multimodal input or output is claimed.

## References / inspiration (no copied code)
RouteLLM (Apache-2.0) — routing/baseline evaluation mindset; Reflexion (MIT) — bounded feedback-driven recovery inspiration; Piston (MIT) — isolated execution boundary inspiration; SWE-bench (MIT) — fixed tasks/tests/explicit outcomes. Independent MVP; no affiliation, copied code, or result claims from these projects.
