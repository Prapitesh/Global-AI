# GovMesh — Devpost Submission Draft (Zyrelyx Global AI Hackathon)

## One-line pitch
GovMesh is a deterministic AI control plane with bounded recovery: it routes coding tasks to eligible models, verifies outputs in an isolated Docker runner, and exports auditable evidence.

## Problem
Teams using AI for code generation often get unverified, non-reproducible outputs. Model choice, retries, and cost/latency tradeoffs are usually ad hoc, and failures are hard to audit.

## Solution
GovMesh accepts a structured coding task, selects a model using a deterministic policy (quality/speed/economy/reliability + cold-start confidence), generates a candidate, verifies it against fixed Java contracts in an isolated Docker sandbox, and optionally performs one bounded reviewer-agent recovery step after a failed verification. Every run stores attempts, verification, hashes, budget/usage, agent calls, and ordered events as JSON evidence.

## What makes it agentic / tool-augmented (bounded)
- **Control plane:** API + scheduler + durable state (Postgres/H2) + idempotency/budgets/timeouts.
- **Routing policy:** deterministic weighted score with offline/privacy gates and cold-start markers.
- **Provider adapters:** local Ollama models by default; OpenAI/Gemini optional (cloud opt-in).
- **Tool use:** isolated Docker verifier (`--network none`, resource limits, read-only FS) as the pass/fail authority.
- **Bounded multi-agent recovery:** optional reviewer model is invoked only after failed verification, with a different eligible model, capped retries, and shared budget.
- **Audit/evidence:** workflow trace, artifact SHA-256, verification outcome, usage/cost estimates (when known), diagnostics, and JSON export.

## Architecture
1. Client submits task (`POST /api/workflows`) with idempotency key and policy.
2. WorkflowService/Persistence validates, enqueues, and claims work durably.
3. Router selects an eligible model (or uses forced model in benchmarks).
4. Provider adapter generates candidate.
5. Verifier runs fixed contract tests in Docker; result is PASS/FAIL/VERIFIER_ERROR/UNKNOWN.
6. RecoveryPolicy may allow one bounded reviewer + retry.
7. Events/attempts/verifications/budgets are persisted; UI/JSON export shows evidence.

## Demo / how to run
```powershell
./demo.ps1
# open http://localhost:8090/
```
- Use **Normal pass / Bounded recovery / Budget guard / Offline routing** presets.
- Use **Run 4-strategy comparison** to compare fixed model A/B, adaptive router, and adaptive router + bounded recovery.
- Export workflow evidence JSON from the UI.

## Evidence & honesty
- Fixture/demo mode is **simulated** and labeled; it is not model-quality evidence.
- Real evidence requires non-fixture profile, real provider/verifier availability, and Docker.
- Benchmarks are small, fixed-contract comparisons (not SWE-bench scale, not general coding quality proof).
- Cost is reported only when provider usage/pricing data is available; otherwise unknown.

## Security / guardrails
- Docker verification: `--network none`, memory/CPU/PID limits, no-new-privileges, cap-drop ALL, read-only mount/tmpfs.
- API guard: auth on non-health routes, origin checks, rate limits, body caps, sanitized errors.
- Production profile requires auth token/credentials; still needs TLS, secret manager, distributed rate limiting, independent security review for public multi-tenant use.

## References / inspiration (no copied code)
- RouteLLM (Apache-2.0) — routing/baseline evaluation mindset.
- Reflexion (MIT, paper + repo) — bounded feedback-driven recovery inspiration.
- Piston (MIT) — isolated execution boundary inspiration.
- SWE-bench (MIT) — fixed tasks/tests/explicit outcomes evaluation practice.

GovMesh is an independent MVP. It does not claim RouteLLM/Reflexion/SWE-bench results, MIT affiliation, or prior Devpost winner status.

## Evidence artifacts (this package)
- eal-evidence-workflow.json — real non-fixture local run (Ollama + Docker verifier, PASS).
- eal-evidence-strategy.json — real 4-strategy comparison (fixed A/B + adaptive router + adaptive router + bounded recovery), small sample.
- evidence-controlled-recovery.json — **simulated/fixture** controlled recovery demo (first attempt fails, reviewer called, next verified attempt passes). Labeled as control-flow demo, not model-quality evidence.
- evidence-budget-guard.json — **negative guard test** (insufficient budget stops before provider call). Not a model failure.
- evidence-postgres-migration.json — PostgreSQL migration evidence (V1-V7 applied on postgres:17 clean schema).
- evidence-environment.json — environment/model/image provenance.

## Limits (be explicit)
- Small sample sizes; not a general coding-quality benchmark.
- Holdout/generalization claims require independent tasks outside these project-authored contracts.
- Real provider cost savings are not claimed without dated pricing inputs and measured usage.
- PostgreSQL/JDBC integration test should also be run in CI with a configured test DB; this package includes direct Postgres migration evidence.
