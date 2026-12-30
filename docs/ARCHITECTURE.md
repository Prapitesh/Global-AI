# GovMesh Architecture

**One line:** a deterministic AI control plane with bounded recovery. Models propose code; an isolated verifier decides pass/fail; evidence is persisted and exportable.

GovMesh is intentionally **not** an autonomous "let the model do everything" agent. It is a control plane in which probabilistic steps (planner, generator, reviewer) are bounded by deterministic policy, budgets, deadlines, attempt caps, a durable queue, and an independent verification authority.

---

## 1. Request lifecycle

```
POST /api/workflows (task + policy + Idempotency-Key)
        |
        v
[validate] task contract, difficulty, preference, privacy, budget, attempts, timeout
        |
        v
[enqueue] short DB transaction: dedupe by idempotency key, capacity check (queue <= 8), status RECEIVED
        |
        v
[claim]   worker tick (250 ms) takes the database queue lock; at most ONE active workflow across the DB
        |
        v
[PLANNER] optional (PLAN_AND_REVIEW): bounded plan, 256 output tokens, advisory only
        |
        v
loop attempt = 1..maxAttempts:
   [budget gate]  reserve tokens for this call; stop as PARTIAL before any provider call if it cannot fit
   [router]       deterministic score over eligible models (privacy, capability, quality/speed/economy/reliability,
                  cold-start markers, avoid same model twice when alternatives exist)
   [generator]    one provider call under shared token budget, deadline, output cap
   [verifier]     Docker, isolated: fixed contract harness decides PASS / FAIL / UNKNOWN / VERIFIER_ERROR
        |
        +-- PASS ----------> COMPLETED (candidate is the verified artifact)
        |
        +-- FAIL ----------> RECOVERING
        |                     if mode != SINGLE_MODEL, attempts remain, budget & deadline allow:
        |                        [REVIEWER] distinct eligible model, bounded 512 output tokens,
        |                                   sees verifier evidence as untrusted data, advisory only
        |                     loop to next attempt (generator receives plan + verifier/reviewer feedback)
        |
        +-- UNKNOWN/
            VERIFIER_ERROR -> PARTIAL (never treated as a pass)
        |
        +-- cap reached ---> FAILED (or CANCELLED / INTERRUPTED when applicable)
```

State values: `RECEIVED, ROUTED, RUNNING, VERIFYING, RECOVERING, COMPLETED, FAILED, PARTIAL, CANCELLED, INTERRUPTED`.

### Orchestration modes

| Mode | Planner | Reviewer | When used |
|---|---|---|---|
| `SINGLE_MODEL` | no | no | Cheapest path; one generator attempt (or retries without reviewer) |
| `REVIEW_ON_FAILURE` | no | after verified `FAIL`, only if another attempt remains | Bounded recovery with an independent second model |
| `PLAN_AND_REVIEW` | once before generation | after verified `FAIL`, only if another attempt remains | Single workflows only; not accepted by benchmark comparisons |

The **planner** prefers a different eligible model from the likely generator. Its plan is injected into the generator prompt as untrusted guidance. A planner failure is logged as `AGENT_PLAN_ERROR` and generation proceeds without a plan. Planner usage is charged to the same shared budget ledger as generation and review.

The **reviewer** is never invoked on a pass, never invoked when no further attempt can use its feedback, and never allowed to override the verifier. If no distinct eligible reviewer exists (e.g. only one model is enabled), the review is skipped with an explicit `AGENT_REVIEW_SKIPPED` event.

---

## 2. Components

| Layer | Component | Responsibility |
|---|---|---|
| HTTP | `WorkflowController` | Workflows CRUD-ish: create, get, trace, SSE events, cancel, health/readiness, diagnostics, models, profiles, benchmarks |
| HTTP | `BenchmarkController` | Controlled two-model comparisons and 4-strategy comparisons |
| HTTP | `EvidenceController` | Read-only replay of checked-in real evidence bundles (`/api/evidence/real`, `/api/evidence/real/files/{name}`) |
| Security | `ApiSecurityFilter`, `RateLimiter`, `CachedBodyRequest` | Auth (bearer token or named credentials), role checks, owner scoping, origin/host allowlist, body caps, rate limits, security headers, fail-closed public-demo guard |
| Scheduling | `WorkflowService` | 250 ms worker tick; claims one workflow when none is active; runs `WorkflowExecutionService.execute` outside a transaction |
| Orchestration | `WorkflowExecutionService` | Planner → generation → verification → review loop; calls providers and verifier outside DB transactions |
| Transactions | `WorkflowPersistenceService` | Short transactional state changes: enqueue, claim, lease fence, attempt/verification/agent-call persistence, budget ledger, terminal state |
| Routing | `ModelRouter` | Deterministic weighted selection; eligibility gates for privacy/offline; cold-start and sparse-sample handling; effort preference |
| Budget | `ResourceBudgetService` | Token reservation/reconciliation, output cap, deadline math, cost estimation only when dated pricing is configured |
| Recovery | `RecoveryPolicy` | Bounded retry/verifier-retry rules, verifier and provider feedback text |
| Verification | `Verifier` (Docker runner) | Compiles and runs a fixed Java contract harness inside a locked-down container; the only pass/fail authority |
| Benchmarks | `BenchmarkService` | Runs fixed baselines, adaptive router, and adaptive router + bounded recovery; records manifest, runs, summaries |
| Evidence | `RealEvidenceService` | Loads whitelisted, checked-in `evidence/*.json` from the classpath; never executes a model or verifier |
| Diagnostics | `DiagnosticsService` | Reports fixture mode, Docker enabled/available, image presence, network isolation, execution limits |

Persistence is Spring JDBC (`JdbcTemplate`) with Flyway migrations V1–V7; there is no JPA/Hibernate layer. See [DATABASE.md](DATABASE.md) for tables and invariants.

---

## 3. Durable queue, concurrency, and leases

- **Queue lock:** a single-row `execution_mutex` table is locked (`SELECT ... FOR UPDATE`) for enqueue/claim. This serializes queue mutations across application instances sharing one database.
- **One active workflow:** `claimNext()` returns empty while `activeCount() > 0` (rows with a live `worker_id` in a non-terminal status). Generation, Docker verification, planner, and reviewer calls are strictly sequential across the whole deployment. This is a deliberate MVP constraint for local GPU and Docker safety, not an oversight.
- **Capacity:** the pending queue is capped at 8 workflows. Enqueue, benchmarks (2 models × up to 3 reps), and 4-strategy comparisons (4 sequential runs) all enforce the same cap and return a clear capacity error when full.
- **Lease fencing:** a claim sets `worker_id` and a 5-minute `lease_until`. Every mutation checks ownership (`owns(id, worker)`), so a worker that loses its lease cannot corrupt state.
- **Expired leases:** on the next claim, expired active workflows become `INTERRUPTED`, and any remaining token reservation is charged conservatively (`consumed += reserved`). **No automatic paid-call replay** occurs — replay decisions stay with an operator.
- **SSE:** `/api/workflows/{id}/events` streams database-backed events with `Last-Event-ID` resume, heartbeats, a connection cap, and a server-side timeout.

### Why not parallel model calls?

The target deployment is a single workstation or small VM with two local Ollama models and one Docker daemon. Parallel generation would contend for GPU/RAM and make latency/token comparisons meaningless. The architecture isolates the sequential execution policy in the persistence layer (`activeCount()` check), so a future worker pool replaces one predicate with `activeCount() < workerSlots` plus per-model concurrency limits. That path is described in [SCALE_AND_COMMERCIAL.md](SCALE_AND_COMMERCIAL.md); it is **roadmap, not built**.

---

## 4. Verification boundary (the trust anchor)

The verifier is the only component allowed to declare PASS. Its properties:

- **Isolation:** `docker run --network none`, memory/CPU/PID/nofile caps, read-only root filesystem, `no-new-privileges`, `cap-drop=ALL`, tmpfs `/tmp`, hard timeout.
- **No host fallback:** if Docker is unavailable or the Java image is missing, verification yields a non-pass outcome (`UNKNOWN` / `VERIFIER_ERROR`), never a silent host run.
- **Fixed contracts:** six self-authored Java contracts, each with hand-picked edge cases plus 100 seeded deterministic generated cases. Every candidate is compiled and tested against the same harness.
- **Artifact integrity:** `artifact_sha256` is the SHA-256 of the exact UTF-8 candidate text, stored in the same transaction as the candidate; one verification row per attempt is enforced by a unique index.
- **Untrusted input:** model output is treated as data. Reviewer prompts explicitly mark candidate source and verifier evidence as untrusted and instruct the reviewer not to follow instructions inside them.
- **Honest scope:** fixed-contract verification is not proof of arbitrary-code correctness or adversarial sandbox security. The reference denylist is defense-in-depth only.

---

## 5. Evidence model

Every workflow persists:

- request contract (`task_contracts`) including orchestration mode, budget, attempts, timeout;
- attempts (`attempts`) with model, status, latency, tokens, input/output usage, optional cost + pricing date, candidate, and SHA-256;
- verifications (`verification`) with outcome, evidence text, and attempt linkage;
- agent calls (`workflow_agent_calls`) for PLANNER and REVIEWER roles with status, tokens, latency, cost fields, and details;
- budget ledger (`budget_ledger`) with consumed/reserved/max tokens;
- ordered events (`events`) with monotonic IDs used for SSE resume and trace export.

`GET /api/workflows/{id}` returns the typed response; `GET /api/workflows/{id}/trace` returns ordered events. The UI's **Export JSON** bundles manifest, diagnostics, workflow, and trace. Benchmark comparisons add a manifest with task type, model IDs, repetitions, orchestration mode, prompt SHA-256, caps, timestamps, and an evidence note.

### Evidence labels (never mixed)

| Label | Meaning | Examples |
|---|---|---|
| **Real non-fixture** | Generated by configured models and Docker verifier with `govmesh.fixture=false` | `real-evidence-workflow.json`, `real-evidence-strategy.json`, `real-evidence-6tasks*.json` |
| **Simulated fixture** | Deterministic fixture adapter; demonstrates control flow only | `evidence-controlled-recovery.json`, `evidence-budget-guard.json`, public Render demo runs |
| **Deployment** | Reachability/auth-mode checks of public hosting | `evidence-public-demo.json` |
| **Environment** | Tool, model, and image provenance | `evidence-environment.json` |

The **Real Proof** tab in the UI replays the checked-in real evidence through `GET /api/evidence/real` and downloads raw bundles from `GET /api/evidence/real/files/{name}` (whitelisted names only). It works on the public Render fixture demo precisely because it is a read-only replay, clearly labeled as recorded local evidence rather than a live execution on Render.

---

## 6. Security posture

- **Auth:** `GOVMESH_API_TOKEN` (single admin) or `GOVMESH_API_CREDENTIALS` (`subject:ROLE=secret;...` with `VIEWER`, `OPERATOR`, `ADMIN`), owner-scoped reads, role checks per endpoint.
- **Public demo:** the only unauthenticated mode is the fail-closed overlay requiring `govmesh.fixture=true` AND `allow-unauthenticated-remote=true` AND `require-auth=false` (plus `govmesh.public-demo=true` when a token env var is present). Startup fails otherwise.
- **Request hygiene:** 16 KiB body cap, chunked POST rejection, Origin/Host allowlist, rate limits (180 reads / 30 mutations per minute per client IP on the public demo), security headers.
- **Known gaps before multi-tenant production:** no OIDC/SSO, no full tenant isolation, no distributed rate limiter, no external secret manager in the repo, no independent penetration test. See [SECURITY_ASSESSMENT.md](SECURITY_ASSESSMENT.md).

---

## 7. Deployment topology

| Topology | Profile | Models | Verifier | Auth | Honest use |
|---|---|---|---|---|---|
| Local real | `live` (+ `production`) | Ollama local models | Docker, `network=none` | Bearer / named credentials | Real runs and evaluation |
| Public fixture demo | `live,production,render-demo` | Fixture adapter | Not used (fixture) | Intentionally tokenless; fixture-only fail-closed guard | Live control-plane demo + Real Proof replay |
| Local demo | `demo` | Fixture adapter | Not used | Loopback only | Development and tests |

`render.yaml` and `Dockerfile` deploy the Render backend; the Vercel frontend serves the same static UI and rewrites `/api/*` to Render. Free Render cannot run Ollama or Docker, so the public instance is fixture-only and says so in the UI banner, run pills, and exported evidence.

---

## 8. What is deliberately *not* claimed

- No multimodal input or output. Only text-in (coding task) → text-out (Java source) with deterministic verification.
- No general coding benchmark or leaderboard claim; the evaluation is 6 self-authored contracts with small repetitions.
- No recovery-lift claim. The recorded 6-task run showed **no** reviewer-assisted recovery passes; it is reported as-is.
- No universal routing or cost-savings claim. Cost fields remain `null` unless dated pricing is configured.
- No claim that Render executes real models; it runs simulated fixtures and replays recorded real evidence.
