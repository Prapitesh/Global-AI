# GovMesh - AI Control Plane (Spring Boot 3.5.7, Java 21)

> **AI code generation is cheap. Trusting it is expensive.**

**Deterministic AI control plane with bounded recovery.** GovMesh routes coding tasks to eligible models, verifies candidates in an isolated Docker runner, and exports auditable evidence (manifest, traces, hashes, diagnostics, verification outcomes).

**Models propose. The verifier decides. Recovery is bounded. Evidence is exportable.**

## Live public demo (simulated, no token needed)
- Frontend: https://govmesh-ai-frontend.vercel.app/ - backend UI: https://govmesh-ai-backend.onrender.com/
- Free Render has no local Ollama or Docker, so the public deployment runs fixture mode. A prominent banner, run pills, and exported evidence all label runs `SIMULATED FIXTURE`; the live demo exercises routing, queue/state transitions, the 3-agent planner→generator→reviewer flow, budgets, persistence, SSE, and evidence export, **not** model quality. Free Render instances may cold-start (~50s).
- **Real Proof tab:** the same UI replays checked-in real local runs (Ollama + Docker, `simulated=false`) via `GET /api/evidence/real`, including the real 6-contract baseline/recovery results (negative recovery result kept visible) and raw JSON downloads. Replay is labeled "recorded real local run", separate from the live fixture mode.

## Why it stands out
- **Real agentic control plane:** durable queue + deterministic policy router + optional planner agent + generator + tool-augmented Docker verifier + bounded reviewer recovery + auditable state. Every agent has an explicit authority boundary; no model can override the verifier.
- **Three orchestration modes:** `SINGLE_MODEL`, `REVIEW_ON_FAILURE`, and `PLAN_AND_REVIEW` (bounded planner agent, 256-token cap, prefers a different model from the generator, failure falls back to generation without a plan).
- **Measured, not claimed:** 4-strategy comparison (fixed A/B, adaptive router, adaptive router + bounded recovery) with JSON evidence exports. The recorded 6-task run showed **no** recovery lift; that result is reported as-is.
- **Guardrails by design:** offline/privacy gates, token budgets shared across planner/generator/reviewer, timeouts, idempotency, rate limits/auth, one-active-workflow lease queue, isolated `--network none` verifier.
- **Honest evidence:** simulated fixture vs real provider/verifier vs calibration/profile observations are labeled separately, in the UI, the API, and the JSON exports.
- **Architecture tab in the UI:** live flow diagram, role/authority matrix, failure handling, and scale/commercial roadmap. Written version: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/SCALE_AND_COMMERCIAL.md](docs/SCALE_AND_COMMERCIAL.md).

## Evidence (included)
- `real-evidence-workflow.json` - real non-fixture local run (Ollama + Docker verifier, PASS).
- `real-evidence-strategy.json` - real 4-strategy comparison (small sample).
- `real-evidence-6tasks.json` - real 6-contract baseline vs recovery run, 1 repetition per task/model/mode (no recovery lift observed; small sample).
- `real-evidence-6tasks-3reps.json` - the same 6-contract run with 3 repetitions per task/model/mode (all runs sequential; if incomplete, treat as partial and keep the 1-rep bundle).
- `src/main/resources/evidence/` - classpath copies replayed by `GET /api/evidence/real` (real bundles and labeled simulated proofs are served as separate sections).
- `evidence-controlled-recovery.json` - simulated controlled recovery (labeled).
- `evidence-budget-guard.json` - budget guard negative test (labeled).
- `evidence-public-demo.json` - tokenless Render/Vercel fixture-demo deployment check (simulated; not model quality).
- `evidence-postgres-migration.json` - V1-V7 applied on postgres:17.
- `evidence-environment.json` - environment/model/image provenance.
- `docs/ARCHITECTURE.md`, `docs/SCALE_AND_COMMERCIAL.md` - architecture, scale path, and commercial notes (roadmap clearly separated from built).
- `docs/DEVPOST_SUBMISSION.md` - submission draft.

## Hackathon control room
- Start the demo and open the browser dashboard with `.\demo.ps1` (Windows/PowerShell).
- The dashboard is served directly by Spring Boot at `http://localhost:8090/`; no Node.js build or external UI service is required.
- Use **Normal pass**, **3-agent flow**, **Bounded recovery**, **Budget guard**, or **Offline routing** presets to show distinct policy outcomes.
- The orchestration selector offers **Single model + verifier** (default), **Planner + generator + reviewer** (`PLAN_AND_REVIEW`), and **Generator + reviewer on failure** (`REVIEW_ON_FAILURE`). The planner runs once before generation (bounded at 256 output tokens, preferred from a different model than the generator, falls back to no plan on error). The reviewer is only called after independent tests fail, must be a different eligible model, and is bounded by the retry cap, deadline, and shared token budget. Both are advisory; the Docker verifier stays the sole pass/fail authority.
- **Real Proof** tab: recorded real local evidence replayed from checked-in JSON (workflow PASS, 4-strategy table, 6-contract table with Wilson intervals and the negative recovery result, labeled simulated proofs, environment, raw bundle downloads).
- **Architecture** tab: control-plane flow diagram, agent role/authority cards, guardrail list, and the scale/commercial path. The top banner always states whether the running instance is the simulated fixture demo or live non-fixture mode.
- The Models view exposes enabled/disabled providers and live profile observations with confidence/cold-start markers (sparse profiles are not reliable rankings).
- The Benchmarks view compares two local models in either orchestration mode; fixture-mode outcomes and review-agent activity are labeled simulated. Summary includes first-attempt pass, final pass, median/average latency, tokens, reviewer overhead, and inconclusive runs.
- Use **Run 4-strategy comparison** (`POST /api/benchmarks/comparisons/strategies`) to run fixed model A, fixed model B, adaptive router (router-selected), and adaptive router + bounded recovery on the same contract; export JSON evidence. This is a small controlled comparison, not a general quality leaderboard.
- Export comparison JSON from the Benchmarks view (`evidence_type=BENCHMARK_COMPARISON_EVIDENCE`, includes manifest + diagnostics).
- Devpost draft: [docs/DEVPOST_SUBMISSION.md](docs/DEVPOST_SUBMISSION.md).
- Demo video script + trial-run checklist (real vs simulated, recording setup, acceptance checks): [docs/DEMO_VIDEO_SCRIPT.md](docs/DEMO_VIDEO_SCRIPT.md).
- Presentation runbook (concurrency, ideal run order, judge Q&A): [docs/PRESENTATION_RUNBOOK.md](docs/PRESENTATION_RUNBOOK.md).
- Submission checklist (Zyrelyx/Devpost requirements mapping): [docs/SUBMISSION_CHECKLIST.md](docs/SUBMISSION_CHECKLIST.md).
- The Benchmarks view also shows runner diagnostics (Docker/image/limits/network isolation) and an architecture/evidence-boundary panel separating simulated fixture, real provider/verifier, and calibration/profile evidence.
- Export a workflow's request, status, attempts, verification, hashes, and ordered event trace as a JSON evidence bundle.
- Copy a bearer token into the **API access** menu only when using a token-protected server. The public Render simulated demo needs no token; a token-protected local/production server still requires one.
- Execution concurrency: one worker loop claims and executes **one workflow at a time** across the database; generation, verification, and any reviewer call run sequentially inside a workflow. Queue capacity is 8 pending items (two-model comparisons allow up to 2 models × 3 reps; the 4-strategy comparison enqueues 4 sequential runs). There is no parallel model execution.
## Run
- Default/live profile: PostgreSQL global (localhost:5432), port 8091. Run configure-local-db.ps1 once, enter your database password privately. config/db-local.properties is excluded from Git. Alternatively set DB_PASSWORD in the launching shell. Never share or commit the local config.
- Demo profile: H2 and simulated AI/verification, port 8090. Run with --spring.profiles.active=demo or the GovMesh Demo IntelliJ run configuration.
- Use exactly one process per port. If testing from IntelliJ stop the previous process running that port first.
- Postman: Import postman/GovMesh_MVP.postman_collection.json and run the collection against localhost:8090 (69 request items, including the "Security hardening checks" and "Validation and edge cases" folders). Negative scenarios deliberately expect 400/401/403/404/405/406/409/413/415, which are correct passing results. The live server is not the fixture test environment.
- Live API smoke check: GET http://localhost:8091/api/health and /api/models.
- Maven: mvn clean test package.
## Structure
- Design inspirations and scope boundaries: [docs/REFERENCE_DESIGNS.md](docs/REFERENCE_DESIGNS.md).
- controller: HTTP endpoints and SSE response formatting (`WorkflowController`, `BenchmarkController`, `EvidenceController` for read-only real-evidence replay).
- dto: validated request and typed API responses.
- service/WorkflowService: submission, validation, scheduling and API-facing orchestration.
- service/WorkflowExecutionService: calls providers and verifier outside database transactions.
- service/WorkflowPersistenceService: short transactional state transitions, budget changes, idempotency and attempt/evidence persistence.
- service/ResourceBudgetService and RecoveryPolicy: budget calculations and bounded retry policy.
- repository: JdbcTemplate SQL and typed row mapping only; no transaction annotations.
- model: typed database projections (JDBC, not JPA).
- enums: all shared enums in one package (WorkflowStatus, AttemptStatus, VerificationOutcome, TaskContract with its test harnesses and prompt hints).
- routing: model selection; provider: model integration; verification: independent tests; exception: sanitized API error handling.
- `REVIEW_ON_FAILURE` adds one independent reviewer-model call after each failed verification when a later generation attempt can use its feedback. Reviewer calls are recorded separately and charged to the workflow budget; the model's comments are untrusted suggestions, never verification evidence.
- Routing trace records weighted Q/S/E/R components, sample counts, privacy exclusions, and previous-model avoidance. `ECONOMY` uses dated input/output price estimates only when every eligible candidate has comparable configured rates; otherwise E remains neutral. Actual reported input/output usage is stored separately from approximate routing estimates.
- security: ApiSecurityFilter, RateLimiter and CachedBodyRequest (authentication, Origin/Host checks, body caps, rate limits, security headers, audit logging).
- src/main/resources/db/migration: Flyway schema migrations V1-V7 (V7 adds benchmark batch manifest metadata; see [docs/DATABASE.md](docs/DATABASE.md)).
- src/test: routing, resource budget, database rollback/idempotency, end-to-end HTTP workflow/SSE/benchmark lifecycle tests and security/hardening tests.

Transactions roll back related database writes together; they do not encompass external HTTP or Docker calls. The same idempotency key with a different contract returns HTTP 409. The typed response uses snake_case consistently for database-derived fields, including H2 demo (previously H2 could return uppercase keys).
## Remaining scope
An internal security self-assessment and code hardening are documented in [docs/SECURITY_ASSESSMENT.md](docs/SECURITY_ASSESSMENT.md); it predates the V5/V6 changes and is not an independent audit. Optional named API credentials now provide `VIEWER`, `OPERATOR`, and `ADMIN` roles, with owner-scoped workflow and benchmark access. This remains a shared single-tenant service, not OIDC/SSO or full tenant isolation. Before public/multi-tenant use, still add TLS termination, external secret storage/rotation, distributed rate limiting, centralized audit/SIEM, supply-chain and independent security testing, retention controls, and a production-grade identity provider. Only small fixed-contract real runs are collected so far (`real-evidence-*.json`); a broad model-quality benchmark and independent holdout evaluation remain uncollected, and the demo profile is simulated.

## Key-free local execution
Cloud calls default OFF (ENABLE_CLOUD_MODELS=false); local model IDs default to ollama (`llama3.2:3b`) and ollama-coder (`qwen2.5:7b` in config, override with `OLLAMA_CODER_MODEL`). The recorded real evidence in this repo used `llama3.2:3b` and `qwen2.5-coder:1.5b` (see `evidence-environment.json`). Override `OLLAMA_MODEL` and `OLLAMA_CODER_MODEL` to match your installed tags. One worker runs at a time and releases models after each generation to limit memory. Docker Desktop must be running and `eclipse-temurin:21-jdk` must exist locally for live verification. No host execution fallback; failure is explicitly recorded. To disable isolated execution set ENABLE_DOCKER_VERIFY=false. The verifier tests a fixed Java contract and does not prove adversarial safety or general correctness. Never expose publicly without the independent security review listed under Remaining scope.
The updated Postman file has 69 request items: 46 original functional requests, a completed-workflow high-cursor SSE replay check (top-level so it runs after the normal workflow in both newman and Postman's folder-first Collection Runner), 7 security hardening checks and 15 validation/edge-case checks. Polling requests repeat until terminal, so executed request/assertion totals vary between runs; the regression passes with 0 failures in both newman and the Postman Collection Runner GUI. On the live server use `smoke-local.ps1` rather than the simulated regression suite. Use `evaluate-local.ps1` for the repeatable six-contract comparison; fixture results are rejected, and an evaluation file is not proof of quality unless it contains definitive live verifier outcomes.

## Bounded agent orchestration (V4 + planner)
- New API requests may set `orchestrationMode` to `SINGLE_MODEL` (backward-compatible default), `REVIEW_ON_FAILURE`, or `PLAN_AND_REVIEW`. Benchmark comparisons accept only `SINGLE_MODEL` and `REVIEW_ON_FAILURE` so comparisons stay fixed-baseline.
- `PLAN_AND_REVIEW` runs one bounded planner call before generation (256 output tokens, shared budget/deadline, prefers a different eligible model than the generator). The plan is advisory guidance appended to the generator prompt; a planner error records `AGENT_PLAN_ERROR` and generation proceeds without a plan. Planner calls are persisted as `workflow_agent_calls` with role `PLANNER` and appear in traces (`AGENT_PLAN_STARTED`, `AGENT_PLAN`).
- In reviewer mode, the workflow may call a distinct eligible model once after a failed independent verification, only when another code-generation attempt remains. Offline mode still excludes cloud models. A reviewer error falls back to the verifier's evidence and charges the reserved budget conservatively.
- Reviewer invocations have their own `workflow_agent_calls` rows and appear in workflow status, event traces, JSON evidence exports, and benchmark overhead totals. They are not counted as code-generation attempts or verification results.
- Benchmark summaries distinguish runs with reviewer calls, first-attempt failures, reviewer-assisted final passes, and reviewer-assisted final failures. This is observational evidence, not proof the reviewer caused a recovery.
- Demo planner/reviewer responses are fixtures and explicitly marked simulated. This is bounded multi-agent orchestration with explicit authority boundaries, not an open-ended autonomous planner or proof of quality gains.

## Extended MVP (V2)
- Flyway V2 adds a durable queue mutex, workflow ownership/lease, benchmark linkage and indexed event cursors. Existing workflow history is retained. Stop all V1 processes before upgrading; never run V1 against the upgraded database.
- The PostgreSQL transaction row lock serializes enqueue, claim and model registry initialization; at most one workflow is executing across instances sharing the database. Queue capacity is eight (including active). Concurrent identical idempotency keys return the same ID. A five-minute claim lease fences database mutations. Expired claims become INTERRUPTED, their reserved tokens are charged conservatively, and they are not automatically replayed. Ordinary deadlines include queue wait; controlled benchmark per-trial deadlines begin when claimed. All instances must use identical model/provider configuration and synchronized clocks.
- Adapters: Ollama (both local model variants), OpenAI and Gemini each have independent classes; OpenAI/Gemini share their compatible-chat transport; demo uses an isolated fixture adapter. Cloud remains opt-in via ENABLE_CLOUD_MODELS plus provider credentials.
- Supported verification contracts: JAVA_SECOND_LARGEST, JAVA_PALINDROME (exact case-sensitive UTF-16 code units), JAVA_ARRAY_SUM (64-bit accumulator), JAVA_BALANCED_DELIMITERS, JAVA_ROTATE_RIGHT, and JAVA_RUN_LENGTH_ENCODE (UTF-16 code units). Each harness runs 8 hand-picked edge cases plus 100 seeded deterministic generated cases. This broadens fixed-contract coverage but does not establish general model quality, independent statistical evidence, arbitrary-task correctness, or adversarial sandbox security. Docker is mandatory for actual tests and must remain isolated; the small reference denylist is defense-in-depth, not a security proof.
- The 69-request Postman demo regression covers new contracts, live event streaming, reconnect cursors, comparison results, invalid comparison inputs, validation/edge cases, artifact-hash verification and security hardening checks. Demo outputs are simulated, never model-quality evidence.

### Artifact hashes and schema V3
- Flyway V3 adds `attempts.artifact_sha256` (lowercase hex SHA-256 of the UTF-8 generated candidate, stored in the same transaction as the candidate), a unique index enforcing one verification result per attempt, indexes for model/benchmark history and a `budget_ledger` check constraint. Pre-V3 attempts keep `artifact_sha256 = null`; the migration is additive and runs on both PostgreSQL and H2.
- `GET /api/workflows/{id}` exposes `artifact_sha256` on each attempt; the Postman normal-workflow check recomputes it from the candidate and verifies it matches.
- Error handling now also returns the JSON envelope for unsupported `Accept` types (406) and for SSE clients requesting an unknown workflow or an invalid cursor (404/400 JSON instead of an empty body or 500).
- Tables, keys, indexes, lifecycle, invariants, integrity SQL and backup/upgrade notes are documented in [docs/DATABASE.md](docs/DATABASE.md).

### Controlled benchmarks
POST /api/benchmarks/comparisons:
```json
{"taskType":"JAVA_PALINDROME","modelIds":["ollama","ollama-coder"],"repetitions":2,"orchestrationMode":"SINGLE_MODEL"}
```
GET /api/benchmarks/comparisons/{id} returns per-run outcomes, input/output token usage, optional estimated cost and reviewer-assisted outcomes. Missing provider usage or cost stays unknown. Two distinct enabled local models only. Same task prompt, output cap, token budget, per-trial timeout, and temperature. Order alternates by round. One to three repetitions per batch; queue capacity still applies. `SINGLE_MODEL` uses one generation attempt; `REVIEW_ON_FAILURE` allows at most one recovery generation and only requests a distinct reviewer after a failed test. Reviewer overhead is separate from generator totals, and neither excludes verifier/runtime overhead. Provider errors/verifier outages are inconclusive. The benchmark includes model load time; small samples are not a statistical ranking.

Optional cost configuration uses `GOVMESH_PRICING_AS_OF=YYYY-MM-DD` and `GOVMESH_MODEL_PRICING='openai=<input-usd-per-million>/<output-usd-per-million>;gemini=<input-usd-per-million>/<output-usd-per-million>'`. Set values from current provider pricing, including the date. `GOVMESH_MODEL_PRICING` is a semicolon-separated list keyed by model IDs (`openai`, `gemini`, `ollama`, `ollama-coder`). No prices are bundled. Actual workflow estimates use provider-reported input/output token counts; missing counts or rates produce unknown cost. Router ECONOMY ranks a same-request estimate using approximate input tokens (system+user characters divided by four) and the configured 512-token generation cap; the trace marks that estimate. Local electricity/hardware cost is not inferred—leave local prices unset unless you have a defensible estimate.

### Reproducible local evaluation
`evaluate-local.ps1` runs all six supported task contracts in both orchestration modes, sequentially comparing the same two enabled local models. Each API batch supports up to three repetitions; `-IndependentBatches` repeats that batch sequence up to ten times without exceeding the queue limit. Evidence is split by task, model and mode; it includes raw runs, latency p50/p95, reviewer recovery observations, token/cost totals and descriptive Wilson 95% intervals over definitive outcomes. The intervals are trial-level summaries, not evidence of population-wide generalization. The script incrementally writes a timestamped JSON file under `evaluation-results\`; interrupted runs retain the pending comparison and remain incomplete. These self-authored Java contracts provide task variety, not a representative benchmark of real-world coding.

Run it against the **live, non-fixture profile** with PostgreSQL, two installed Ollama models, and Docker verification enabled:
```powershell
.\evaluate-local.ps1 -ModelIds @("ollama","ollama-coder") -Repetitions 3 -IndependentBatches 5 -RunLabel "local-2026-12-28"
```
The script requires HTTPS for non-loopback hosts and reads an optional API token from `GOVMESH_API_TOKEN`; it never includes the token in the evidence file. Configure `OLLAMA_MODEL` and `OLLAMA_CODER_MODEL` to installed tags before starting the server. It refuses simulated results and requires definitive verifier outcomes. More independent batches take longer; retain the raw evidence and treat repeated runs of these fixed tasks as limited evidence, not a general coding benchmark.

### Continuous integration
The GitHub Actions workflow runs the Maven verification suite, applies Flyway migrations to an isolated PostgreSQL schema, and executes the live Docker verifier against a trusted reference and an incorrect candidate. Locally, set `GOVMESH_POSTGRES_TEST_URL`, `GOVMESH_POSTGRES_TEST_USER`, and `GOVMESH_POSTGRES_TEST_PASSWORD` for a disposable PostgreSQL test database; set `GOVMESH_DOCKER_TESTS=true` and pull `eclipse-temurin:21-jdk` to enable the verifier test, then run `mvn verify`. The PostgreSQL test creates and drops only a uniquely named schema. These integration tests are skipped when their opt-in settings are absent. CI checks the database/verifier paths, but does not run provider/model-quality comparisons.

### Continuous SSE
GET /api/health is a liveness check; GET /api/health/ready checks database connectivity and reports the bounded queue and worker status. GET /api/workflows/{id}/events returns text/event-stream while the workflow runs. Each trace has its database event ID; reconnect with Last-Event-ID to resume after the last event. Heartbeats are sent approximately every ten seconds; terminal event closes the stream. Eight streams per instance; 180-second connection timeout; reconnect as necessary. With auth enabled use fetch streaming with an Authorization header rather than native EventSource (which cannot set arbitrary headers).

### Production-mode safeguards
Local development remains loopback-only and key-free. For production use profiles live,production, supply either `GOVMESH_API_TOKEN` (single admin identity) or `GOVMESH_API_CREDENTIALS` (named role credentials) via a secret manager/environment, and set database credentials through DB_URL, DB_USER, DB_PASSWORD or the ignored local config. Credential format: `subject:ROLE=secret;subject:ROLE=secret`, with roles `VIEWER`, `OPERATOR`, or `ADMIN` and a unique secret of at least 32 characters per subject. Rotation accepts old and new credentials together during a restart window; remove the old value afterward. Named credentials are owner-scoped for workflow and batch reads; admins can access all. Model/profile summaries remain shared, and there is no OIDC, tenant-specific encryption, or distributed rate limiter.
```powershell
# Set GOVMESH_API_TOKEN or GOVMESH_API_CREDENTIALS privately before launch.
java -jar target/global-ai-0.1.0.jar --spring.profiles.active=live,production
```
Production requires authentication at startup. `GOVMESH_API_TOKEN` remains a single-admin compatibility option; `GOVMESH_API_CREDENTIALS` supports named `VIEWER`, `OPERATOR`, and `ADMIN` credentials. Requests over 16 KiB and chunked POST bodies are rejected. SSE and queue capacity are bounded. For public deployment terminate TLS at a trusted reverse proxy, keep backend private, use managed identity/secret rotation, distributed gateway rate limits, centralized audit/retention, least-privileged database and sandbox credentials, and perform independent security/load testing. Do not expose the non-fixture demo or a production backend publicly without authentication; the only supported unauthenticated public mode is the fixture-only `render-demo` overlay described below. Named credentials provide shared-single-tenant owner scoping, not full multi-tenant isolation; this MVP is not certified production-ready.

### Public Render demo
The included `Dockerfile` and `render.yaml` deploy `live,production,render-demo`: PostgreSQL persistence, HSTS, and the origin allowlist remain enabled, while the `render-demo` profile enables simulated fixture generation/verification because free Render instances do not provide local Ollama or Docker. The public demo is intentionally **tokenless in fixture-only mode** (`govmesh.public-demo=true` together with `govmesh.fixture=true`, `govmesh.allow-unauthenticated-remote=true`, and `govmesh.require-auth=false`); startup fails closed unless all of those hold, and the public service must not carry real provider keys or Docker access. Public demo rate limits are 180 general / 30 mutation requests per minute per client IP, with the same 16 KiB body caps and origin guard. Workflow responses and the UI banner/pill label these runs `SIMULATED FIXTURE`; real non-fixture runs require the `live` profile with local Ollama and Docker and bearer-token auth. Any token left in the Render environment is ignored while public fixture-demo mode is active; rotate it if it was previously shared. The Vercel frontend proxies `/api` to the Render service; the production profile allowlists `https://govmesh-ai-frontend.vercel.app` and `https://govmesh-ai-backend.onrender.com` by default (override with `GOVMESH_ALLOWED_ORIGINS`).

### Security hardening
- Every response carries security headers (CSP denies by default and allows only same-origin scripts/styles/API connections, frame denial, `nosniff`, no-referrer, no-store, CORP/COOP, disabled browser features); the production profile adds HSTS.
- The request guard (`govmesh.security.ApiSecurityFilter`) authenticates every non-health API route, canonicalizes paths before matching (matrix parameters and duplicate slashes cannot bypass checks), rejects cross-origin `Origin` values unless same-origin or listed in `GOVMESH_ALLOWED_ORIGINS`, caps mutating bodies at 16 KiB by actual streamed bytes (chunked included), requires `application/json` for non-empty bodies, and applies per-client general/mutation rate limits (default 240/60 per minute, `429` with `Retry-After`). Health checks are exempt from auth and rate limiting.
- Without configured authentication the API only accepts loopback clients using a loopback `Host` header (blocks DNS rebinding), except in the explicitly enabled fixture-only public Render demo described above. The production profile enables HSTS and requires either a ≥32-character `GOVMESH_API_TOKEN` or valid `GOVMESH_API_CREDENTIALS` at startup unless the fixture-only public-demo overlay is active.
- Errors use a sanitized JSON envelope; stack traces and framework internals are never returned. Provider responses are read with a 256 KiB cap. Denied requests are logged to the `com.govmesh.security.audit` logger without credentials or bodies.
- Rate limits and audit logs are per instance/local; TLS, SSO/RBAC, distributed limiting and independent testing remain deployment responsibilities (see the assessment's residual risks and deployment checklist).

