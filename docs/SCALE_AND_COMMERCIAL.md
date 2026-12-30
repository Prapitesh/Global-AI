# Scale and Commercial Notes (honest version)

This document separates **what exists and is verified today** from **what a production path would require**. Nothing in the roadmap section is claimed as built.

---

## 1. The wedge

**AI code generation is cheap. Trusting it is expensive.**

Teams adopting coding agents hit the same wall: a model output looks plausible but there is no cheap, policy-aware way to answer "which model ran, under what budget and privacy rules, who verified it, what exactly passed, and what happens when it fails?" GovMesh is the control plane that answers those questions for a narrow, verifiable unit of work.

### Beachhead buyer

Platform engineering / AI infrastructure teams in regulated or cost-sensitive organizations that are rolling out AI coding assistance and need:

1. **Policy routing** — privacy/offline constraints, quality vs speed vs economy preference, provider allowlists.
2. **Independent verification** — a tool boundary that models cannot talk their way past.
3. **Bounded recovery** — explicit retry/reviewer caps instead of open-ended autonomous loops.
4. **Audit evidence** — a per-task bundle (manifest, diagnostics, attempts, hashes, verification, agent calls, budget) that plugs into existing change-review and audit processes.

These teams already pay for model access and CI; the missing piece is control and evidence, not another code generator.

### Why now

- Teams mix local models (Ollama-class) and hosted models; routing and privacy policy are ad hoc.
- Coding agents are moving from autocomplete to multi-step workflows, raising the cost of unverified output.
- Regulated buyers need per-decision traces before expanding agent autonomy.

---

## 2. What is verified today (MVP boundary)

| Capability | Status | Evidence |
|---|---|---|
| Durable DB-backed queue, queue cap 8 | Built, tested | Flyway V2, integration tests, `GET /api/health/ready` |
| One active workflow across instances, lease fencing, `INTERRUPTED` on lease expiry | Built, tested | `WorkflowPersistenceService.claimNext`, repository lease checks |
| Deterministic policy router with cold-start markers | Built, tested | Router unit/integration tests, `/api/models/profiles` |
| Sequential planner → generator → verifier → reviewer orchestration | Built, tested (fixture + integration) | `OrchestrationMode.PLAN_AND_REVIEW`, `AGENT_PLAN*` events, planner integration tests |
| Isolated Docker verifier, no host fallback | Built, tested (live optional) | Diagnostics, `--network none` flags, recorded real evidence |
| Shared token budget + deadline across generator, planner, reviewer | Built, tested | `evidence-budget-guard.json`, budget integration tests |
| 6 fixed Java contracts, SHA-256 artifact hashes | Built, tested | Tests, real evidence bundles |
| 2-model benchmarks + 4-strategy comparison with manifest | Built, tested | `real-evidence-strategy.json`, benchmark integration tests |
| Real evidence replay in the UI | Built, tested | `GET /api/evidence/real`, `RealEvidenceServiceTest` |
| Dual local models (llama3.2:3b, qwen2.5-coder:1.5b) | Verified on dev machine | `evidence-environment.json` |
| Public tokenless fixture demo (Render + Vercel) | Live, verified | `evidence-public-demo.json` |
| Named-credential roles, owner scoping, rate limits, body caps | Built, tested | Security tests, `docs/SECURITY_ASSESSMENT.md` |
| PostgreSQL 17 migrations V1–V7 | Verified | `evidence-postgres-migration.json` |

### Honest limitations

- Sequential execution only: one workflow at a time, no parallel model calls.
- Two local models on a single workstation; small samples; six self-authored tasks.
- No recovery lift observed in the recorded 6-task run (1 rep). The reviewer added latency without a verified win.
- Simulated fixture mode is what the public Render deployment can run; real hosting of Ollama + Docker requires a paid/self-hosted VM.
- Shared single-tenant security model; no SSO/OIDC, no distributed rate limiter, no independent audit.
- No pricing configured; cost fields are `null` unless dated rates are supplied.

---

## 3. Now vs future plan (mapped to current gaps)

The current design already isolates the two things that block horizontal scale - queue concurrency and verification isolation - so the migration is localized rather than a rewrite. Items marked **Now** are implemented or safe to claim now; **Future** is roadmap (not built).

| Gap | Now (implemented / pre-deadline) | Future (roadmap) | Why credible |
|---|---|---|---|
| Parallelism / scale execution | Sequential by design: 1 active workflow (`execution_mutex` + `activeCount()==0`), queue cap 8, 2 local models, no parallel model calls. UI/docs state this explicitly; lease fencing and `INTERRUPTED` handling are already real. | Lease-based worker pool (`activeCount() < workerSlots`), per-model/provider concurrency caps, separate verifier workers, heartbeat/metrics, load tests. | Claim/lease/ownership checks already exist; only the concurrency predicate and worker scheduling expand. |
| Evaluation size | 6 fixed self-authored Java contracts; 1-rep real 6-task bundle recorded; 3-rep real run in progress (publish only when `complete=true`). Real-evidence replay UI exposes raw JSON. | Larger held-out task packs/languages, 5–10+ reps, trial-level confidence intervals, independent harnesses, dated baseline snapshots, SWE-bench-style external runs only when actually executed. | Harness + evidence export + benchmark manifests already exist. |
| Recovery lift unproven | Report negative result as-is (no reviewer-assisted recovery pass observed in recorded 6-task run; reviewer added latency). No cherry-picked lift claim. | Prompt/model tuning by failure class, heterogeneous model pools, reviewer only where failure taxonomy indicates value, measured pass-rate delta with enough reps; keep failures visible. | Reviewer/planner calls, outcomes, and latency are already recorded per run. |
| Agentic depth bounded/minimal | Bounded planner + generator + verifier + reviewer with explicit authority: planner/reviewer advisory, verifier decides. Token caps, shared budget/deadline, planner fallback on error, agent-call traces/events. | Structured plan schema + validation, tool-using planner (reads verifier/test evidence), strict multi-step repair loop with budget/step caps, failure-taxonomy routing, replayable agent traces. | Current agent-call persistence and bounded-budget model can carry richer step types. |
| Real hosted live demo gap | Public Render/Vercel is fixture-only (free tier has no Ollama/Docker) with explicit SIMULATED banner; Real Proof tab replays recorded real local Ollama+Docker evidence. Real local demo/video is the undeniable live proof path. | Paid/self-hosted VM with Docker + Ollama + HTTPS/auth, persistent volume, optional scheduled smoke run storing evidence bundles, public recorded-run gallery. | Same app/profile model already supports live non-fixture mode locally. |
| Single modality / narrow domain | Text-only Java task -> candidate code -> deterministic test verdict. Not claimed as multimodal; control-plane pattern is modality-agnostic. | Add a real second modality only with deterministic checks (e.g., screenshot/log input tied to tests/diffs), separately labeled evidence. | Verifier boundary and evidence model are independent of input modality. |
| Productization gaps | Single-tenant MVP: named credentials/roles, owner scoping, rate limits, body caps, fail-closed public demo guard, optional dated pricing fields. CI workflow exists but push is blocked by token scope. | OIDC/SSO, tenant isolation, external secret manager, distributed rate limiting, audit/SIEM export, retention controls, signed artifacts/images, SBOM/dependency scanning, independent security review, metered cost (`tokens * dated rates`). | Role/owner/auth seams and evidence/cost fields already exist as seeds. |

### Scale path (technical)

| Stage | Today | Next step | Why it is credible |
|---|---|---|---|
| Workers | 1 global active workflow guarded by `execution_mutex` + `activeCount()==0` | Lease-based worker pool: `activeCount() < workerSlots`, per-model concurrency caps, same claim/lease fencing | Claims and leases already exist; only the concurrency predicate changes |
| Routing policy | Deterministic weighted score, database profiles | Per-tenant policy packs and provider allowlists; calibrated priors per task family | Router already produces component-level trace details |
| Verification | Single Docker daemon, 6 Java contracts | Verifier pool with per-language images, signed harness versions, result cache by artifact hash | Verifier is already a separate tool boundary keyed by task type and artifact hash |
| Persistence | PostgreSQL (H2 for local demo) | Managed PostgreSQL, read replicas for evidence queries, object storage for bundles | JDBC + Flyway already in place; evidence export is already a JSON bundle |
| Ingress | Single instance + per-IP in-memory limits | Gateway/edge rate limits, org SSO (OIDC), RBAC, tenant isolation | Roles and owner scoping exist as a seed |
| Evidence | JSON export + SSE trace | Immutable evidence retention, SIEM/audit export, retention policies | Event log and hashes already exist |
| Pricing | Optional dated pricing inputs; local cost not inferred | Metered usage from provider-reported tokens against dated price tables | Token usage is captured per call (input/output/estimated cost fields exist) |

### What would falsify the plan

- If real traces show verification cost dominates latency and drowns routing savings, the value shifts toward fewer, more targeted verification passes (caching by artifact hash helps).
- If buyers only want cloud-hosted models, the local Ollama path matters less; the router and verifier boundary still apply.
- If buyers require sub-second feedback, async verification workflows need tighter CI integration than the current submit-and-poll UI.

---

## 4. Commercial hypotheses (not validated)

These are hypotheses to test with design partners; no traction, revenue, or pricing is claimed.

1. **Wedge product:** self-hosted or private-cloud GovMesh runner that wraps an existing coding agent or CI step: policy routing + verification + evidence bundle. Priced per verified run or per seat.
2. **Expansion:** team dashboard with retained evidence, policy packs per repo, and verifier pools. Priced per organization tier.
3. **DIY substitute:** teams can wire a router and Docker themselves. The defensible part is the combined policy + bounded recovery + audit bundle, not any single component.
4. **Main cost drivers:** model inference (local GPU or API tokens), Docker verification time, and evidence storage. Routing savings only become a quantified claim once dated pricing is configured and measured.

### Next commercial proof (90 days)

- 3–5 design-partner interviews with platform/AI-infra leads in regulated or cost-sensitive orgs.
- One pilot on a real repository task family with held-out tests (not just six self-authored contracts).
- Measure: verified pass rate, reviewer-assisted recovery rate with confidence intervals, cost per verified pass vs fixed baseline, and time saved in review.
- Publish results including negative ones, with the same labeling discipline as the current evidence bundles.

---

## 5. Mapping to hackathon rubric (Zyrelyx Global AI Hackathon)

| Criterion | Weight | Where GovMesh shows it |
|---|---|---|
| Technical Architecture & Engineering Depth | 35% | Durable queue + leases, deterministic router, 3-agent bounded orchestration (`PLAN_AND_REVIEW`), isolated Docker verifier, shared budget ledger, SHA-256 artifact hashes, Flyway V1–V7, typed evidence bundles, security filter with roles and fail-closed public-demo mode |
| Innovation & Originality | 25% | "Models propose, verifier decides" control plane; bounded reviewer with explicit skip/budget rules; real evidence replay with negative results kept visible; planner different from generator |
| Real-World Utility & Scalability | 25% | Clear beachhead buyer, verified MVP boundary, concrete worker-pool/verifier-pool scale path, generous cost/evidence hooks, live public demo + real local evidence |
| Execution & Demo Clarity | 15% | Live Render/Vercel fixture demo, Real Proof tab with raw JSON downloads, Architecture tab, presets for normal/3-agent/recovery/budget/offline, one-command local run, runbook + video script |

See [PRESENTATION_RUNBOOK.md](PRESENTATION_RUNBOOK.md) and [DEMO_VIDEO_SCRIPT.md](DEMO_VIDEO_SCRIPT.md) for the demo flow.
