# GovMesh AI — Enterprise Security Assessment

| Field | Value |
| --- | --- |
| Assessment ID | GM-SEC-2026-12-27 |
| Version | 1.0 |
| Date | 27 December 2026 |
| Scope | `com.govmesh:global-ai` backend (Spring Boot 3.5.7, Java 21), its configuration, database schema, Docker-isolated verifier, and Postman regression collection in this repository |
| Assessment type | Internal, AI-assisted design review + manual code review + threat model + automated verification |
| Overall residual risk | **Medium for controlled local / single-tenant use; High for public multi-tenant exposure** until the organizational items in §10 are completed |

> **Independence and certification statement.** This is an internal self-assessment performed by the engineering side of the project. It is **not** an independent penetration test, red-team exercise, SOC 2 / ISO 27001 audit, or certification. No claim of enterprise certification or "production-ready" status is made. The residual risks in §9 must be accepted by the system owner before any exposure beyond loopback.

> **Scope note.** This assessment documents the code and verification evidence from its stated review period. The later V4 `REVIEW_ON_FAILURE` reviewer-agent path, V5/V6, multi-credential authorization, and six-contract harness expansion are not covered by the assessment's manual review or live-provider results; they need separate security review and live-path verification before those claims can be extended to them. The historical `PASS 8/8` evidence below refers to the earlier harness; each current contract has 8 hand-picked plus 100 seeded deterministic cases, and trusted reference solutions are validated by unit tests.

---

## 1. Executive summary

GovMesh AI accepts a coding task contract, routes it deterministically to an eligible model, executes generation through per-provider adapters, verifies the candidate in a disposable Docker container, applies bounded recovery, and records events, attempts, budgets and evidence in PostgreSQL. The security posture is dominated by three assets: the **API access token**, **provider credentials / database password**, and the **host Docker daemon used to isolate untrusted generated code**.

**Baseline strengths already present before this assessment**

- Loopback-only binding by default (`server.address=127.0.0.1`), with production profile requiring a ≥32-character bearer token at startup.
- Parameterized SQL only (`JdbcTemplate` placeholders throughout `WorkflowRepository`); no string-concatenated queries, no JPA/Hibernate surface, no XML parsing, no template engines.
- A single durable state machine with database row-lock serialization, one active workflow, a bounded queue (8), bounded SSE streams (8) and a claim lease that prevents silent replay of paid calls after a crash.
- Token-budget reservations and conservative charging when provider usage is unknown; offline tasks are filtered to local models only; cloud models are disabled by default.
- Docker verifier baseline: `--network none`, `--read-only`, `--cap-drop ALL`, `no-new-privileges`, non-root `10001:10001`, `--pids-limit`, memory/CPU limits, `--pull never`, `--log-driver none`, fixed source filenames, `javac -proc:none`.
- Demo fixtures are explicitly flagged `simulated`; secrets are read from environment variables or a git-ignored, ACL-restricted local file.

**What this assessment changed**

Twelve code/configuration weaknesses (`SEC-01` … `SEC-12`, §8) were identified and remediated in the same change set that produced this report, including one latent authorization-bypass class (matrix-parameter / duplicate-slash path variants), DNS-rebinding exposure in loopback-only mode, chunked-body limits bypass, missing Origin validation, missing rate limiting, missing security headers, error-message leakage, unbounded provider response buffering, and verifier hardening gaps. All enums were also consolidated into `com.govmesh.enums` as requested.

**Verification performed after remediation**

| Check | Result |
| --- | --- |
| `mvn clean test` | **72 tests, 0 failures, 0 errors** (41 security/hardening tests + 21 completion-pass API/database/policy tests + 10 pre-existing) |
| Postman/Newman demo regression (port 8090) | **0 failures** across 69 collection items: 47 top-level (46 functional requests + completed-workflow high-cursor SSE replay check) + 7 security checks + 15 validation/edge-case checks. Latest runs: newman 122 request executions / 176 assertions / 0 failures; Postman Collection Runner GUI 134 tests passed / 0 failed (0 errors, 0 skipped). Executed totals vary with terminal-state polling. |
| Live profile (PostgreSQL + Ollama + Docker, port 8091) | Flyway **V3** applied on PostgreSQL 18.6; real workflow `03694fe0-…` **COMPLETED**, `ollama-coder`, 265 tokens, 9.06 s, verifier **PASS 8/8**, `simulated=false`, `artifact_sha256` equals SHA-256 of the candidate; earlier runs `e11fbd56-…` COMPLETED (8.0 s) and wrong candidates genuinely failed by the independent harness |
| Production profile (port 8092) | Startup **fails fast** without `GOVMESH_API_TOKEN`; with a 64-char token: health 200 + HSTS/CSP, `/api/models` 401 → 401 → 200, evil `Origin` 403, unknown route 401 unauthenticated / 404 authenticated |
| Container isolation probe | Network blocked (`SocketException`), `/src` write blocked (`FileSystemException`), only `noexec/nosuid/nodev` `/tmp` writable, `uid=10001` |

**Completion pass (same day).** A follow-up backend/database completion pass added Flyway `V3` (artifact SHA-256 column, unique verification-per-attempt index, model/benchmark indexes, budget check constraint), persisted and exposed the SHA-256 of every generated candidate, closed two error-envelope gaps (unsupported `Accept` types returned an empty 406; SSE `Accept` on an unknown workflow returned 500 — both now return the JSON error envelope), added 21 automated tests including a full HTTP workflow/SSE/benchmark lifecycle suite, and expanded the Postman collection with a 15-request "Validation and edge cases" folder, a completed-workflow high-cursor SSE replay check (top-level, after the normal workflow, so it works in both newman and Postman's folder-first Collection Runner) and an artifact-hash check. Details are in §11 and `docs/DATABASE.md`.

**Bottom line.** The MVP is materially hardened and all in-scope technical controls are verified by automated tests. It is **not yet suitable for direct public internet exposure or multi-tenant use**: per-user identity/RBAC, TLS termination, gateway rate limiting, secrets management, centralized audit/SIEM, encrypted-at-rest data governance, supply-chain scanning and an independent penetration test remain organizational or platform work (§9, §10).

---

## 2. System, assets and trust boundaries

### 2.1 Components

| Component | Technology | Exposure |
| --- | --- | --- |
| HTTP API | Spring Boot 3.5.7, embedded Tomcat 10.1.48, port 8090 (demo H2) / 8091 (live PostgreSQL) / 8092 (tested production) | Loopback by default; public only behind TLS reverse proxy when explicitly configured |
| Control plane | `WorkflowService`, `WorkflowExecutionService`, `WorkflowPersistenceService`, `ModelRouter`, `RecoveryPolicy`, `ResourceBudgetService` | In-process |
| Durable store | PostgreSQL 18.6 (`global` DB), Flyway migrations `V1`, `V2`, `V3`; H2 in-memory for the demo profile | `localhost:5432`; JDBC with password from env or `config/db-local.properties` |
| Provider adapters | `OpenAiAdapter`, `GeminiAdapter` via `CompatibleChatAdapter`; `OllamaAdapter`; `FixtureAdapter` (demo) | Outbound HTTPS to api.openai.com / generativelanguage.googleapis.com when `ENABLE_CLOUD_MODELS=true`; HTTP to `127.0.0.1:11434` |
| Isolated verifier | `Verifier` → Docker CLI → disposable `eclipse-temurin:21-jdk` container | Local Docker daemon; container has no network, read-only rootfs, non-root user |
| API clients | Postman/Newman, `smoke-local.ps1`, future dashboard | Bearer token (production) or loopback-only (local/demo) |

### 2.2 Trust boundaries

```
 [Untrusted]                   [Trusted control plane boundary]                    [External / lower trust]
 Browser / Postman  ──HTTP──▶  ApiSecurityFilter ─▶ Controllers ─▶ Services ─┬─▶ PostgreSQL (localhost)
 (bearer token or              (headers, auth, Host pinning,  (state, budget, │
  loopback only; Origin         Origin guard, 16 KiB body      policy)         ├─▶ Provider APIs (TLS, opt-in cloud)
  check; 16 KiB body cap)       cap, rate limit, audit)                        └─▶ Docker CLI ─▶ disposable container
                                                                                     (untrusted generated code, no network,
                                                                                      read-only, non-root, resource-limited)
```

| Boundary | Data crossing | Protection |
| --- | --- | --- |
| Client → API | Task contract, prompts, idempotency key, bearer token, workflow IDs | TLS at reverse proxy (deployment responsibility); bearer token; Origin/Host checks; size/rate limits |
| API → PostgreSQL | Contracts, prompts, attempts, candidates, verification evidence, budget ledger, events | Parameterized SQL; least-privilege DB role (deployment responsibility); transactions; row locks |
| API → Provider APIs | Prompt text, system prompt, model name, API key | Outbound TLS; API key only in `Authorization` header; cloud calls disabled unless `ENABLE_CLOUD_MODELS=true`; offline privacy mode restricts to local models |
| API → Docker daemon | Untrusted Java source, fixed test harness | Docker CLI on the API host; container hardened flags (§4); host temp directory cleaned in `finally` |
| Container → External | None by design | `--network none`; no host mounts except read-only `/src`; `/tmp` tmpfs with `noexec,nosuid,nodev` |

### 2.3 Assets and classification

| Asset | Classification | Where stored / handled | Notes |
| --- | --- | --- | --- |
| `GOVMESH_API_TOKEN` | Secret, critical | Environment variable only (`govmesh.api-token`) | Never accepted in URLs, query strings or cookies; never logged; SHA-256 digest compared in constant time |
| Provider API keys (`OPENAI_API_KEY`, `GEMINI_API_KEY`) | Secret, high | Environment variables read per request | Not persisted; not sent to containers; sent only to the matching provider host over HTTPS |
| DB credentials | Secret, high | `DB_PASSWORD` env or `config/db-local.properties` (git-ignored, ACL restricted by `configure-local-db.ps1`) | Local file stores password as Unicode escapes; rotate if the workstation is shared |
| Task prompts, candidate code, verification evidence | Internal / potentially confidential | PostgreSQL tables `task_contracts`, `attempts`, `verification_results`, `execution_events` | Plaintext at rest (rely on disk/DB encryption); retention policy is an owner responsibility (RES-08) |
| Generated code | Untrusted | Stored in `attempts.candidate` (≤24 000 chars enforced at verification); executed only inside container | Never compiled or executed in the application JVM |
| Security audit events | Internal | SLF4J logger `com.govmesh.security.audit` at WARN | Contains status, method, sanitized path, remote address, fixed reason; no credentials or body |

---

## 3. Methodology

1. **Design and configuration review** of `pom.xml`, `application.properties`, `application-demo.properties`, `application-live.properties`, `application-production.properties`, Flyway `V1`–`V3` migrations, `.gitignore`, `config/`, `.run/` configurations and helper scripts.
2. **Manual line-by-line code review** of every production source file (35 Java files before the change), the three existing test classes, and all 46 Postman requests/assertions.
3. **Threat modelling (STRIDE)** across the trust boundaries in §2.2, including abuse cases specific to this system: prompt/code injection into the verifier, Docker socket abuse, queue/SSE exhaustion, lease replay, provider response flooding, path-normalization auth bypass, DNS rebinding against a loopback-bound developer server, and cross-origin browser calls.
4. **Static checks** confirming: all SQL uses bind parameters; no dynamic class loading or expression evaluation; no user-controlled URLs in outbound calls (provider endpoints and `127.0.0.1:11434` are fixed); no XML/template/deserialization sinks; no actuator or Spring Security surface to misconfigure; no stack traces in error bodies.
5. **Remediation** of findings in code and configuration, followed by:
   - 41 new security/hardening automated tests (unit, filter-level, MockMvc integration, bounded HTTP provider client, verifier policy), plus 21 completion-pass tests (full HTTP workflow/SSE/benchmark lifecycle, artifact-hash persistence, benchmark and recovery policy, JSON 406/404 error envelope);
   - 7 new Postman security checks, 15 validation/edge-case checks and a completed-workflow high-cursor SSE replay check in the demo regression;
   - live-profile end-to-end execution with a local model and Docker-isolated verification;
   - production-profile runtime checks (fail-fast startup, bearer enforcement, headers, Origin guard);
   - a direct Docker isolation probe confirming network/read-only/non-root enforcement.
6. **Residual risk analysis** and production readiness checklist (§9–§11).

**Limitations of this assessment.** No external penetration test, fuzzing campaign, browser/UI testing (no React dashboard exists in this repository), load test, cloud-provider live call (no cloud credentials in scope; cloud calls default OFF), or live CVE database scan was performed. Dependency versions were inventoried (§12) but not checked against a vulnerability feed.

---

## 4. Security controls after remediation

### 4.1 Request guard (`security/ApiSecurityFilter.java`, `RateLimiter.java`, `CachedBodyRequest.java`)

| Control | Behavior | Configuration |
| --- | --- | --- |
| Default-deny | Every request is checked. Only `/api/health` is exempt from authentication and rate limiting. The path is canonicalized (matrix parameters stripped, duplicate slashes collapsed) before matching, closing `/api;/…` and `//api//…` bypasses. | Built in |
| Authentication | `Authorization: Bearer <token>` for all non-health routes when a token is configured. Comparison uses SHA-256 digests with `MessageDigest.isEqual` (constant time, no length leak). Failures return `401` + `WWW-Authenticate: Bearer`. | `govmesh.api-token` / `GOVMESH_API_TOKEN`; production requires ≥32 chars at startup |
| Local loopback mode | When no token is configured, requests are accepted only from loopback addresses (`127.0.0.0/8`, `::1`, IPv4-mapped) **and** only when the `Host` header is a loopback name (blocks DNS-rebinding). Remote attempts get `403`. | Default for `live`/`demo`; never expose publicly |
| Origin guard | Any request carrying an `Origin` header must be same-origin (scheme + host + effective port) or match the allowlist. `Origin: null` is rejected. No CORS response headers are emitted; the API is intended for same-origin / server-to-server use. | `govmesh.allowed-origins` / `GOVMESH_ALLOWED_ORIGINS` (comma-separated origins) |
| Rate limiting | Fixed one-minute window per client address: general API limit and a stricter mutation (`POST/PUT/PATCH/DELETE`) limit. Rejections return `429` with `Retry-After`. Tracking table is bounded to 10 000 clients and purged each minute; overflow fails closed for new keys. Health checks are exempt. | `govmesh.rate-limit.requests-per-minute` (default 240, env `GOVMESH_RATE_LIMIT_PER_MINUTE`), `govmesh.rate-limit.mutations-per-minute` (default 60, env `GOVMESH_MUTATION_LIMIT_PER_MINUTE`) |
| Body limits | Mutating requests are bounded to **16 KiB** by actually reading at most 16 385 bytes — `Content-Length` is not trusted, so chunked or misdeclared bodies cannot bypass the cap. Authenticated JSON body is cached and replayed to Spring. Oversized → `413` (with `Connection: close` when declared). | Built in (`MAX_BODY_BYTES = 16 * 1024`) |
| Media type / encoding | Non-empty mutating bodies must be `application/json` (or `application/*+json`); other types → `415`. `Content-Encoding` other than `identity` → `415` (prevents compressed-payload filter bypass). Empty POST (e.g. `/cancel`) remains valid. | Built in |
| Security headers | On every response: `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'`, `Referrer-Policy: no-referrer`, `Permissions-Policy` (camera/mic/geo/etc. disabled), `Cross-Origin-Resource-Policy: same-origin`, `Cross-Origin-Opener-Policy: same-origin`, `Cache-Control: no-store`, `Pragma: no-cache`. | Built in |
| HSTS | `Strict-Transport-Security: max-age=31536000; includeSubDomains` when enabled. Enabled by the production profile; optional elsewhere when TLS terminates at a proxy. | `govmesh.hsts-enabled` |
| Audit logging | Every rejection emits a WARN event to logger `com.govmesh.security.audit`: `status`, `method`, sanitized `path` (CR/LF/tab stripped, truncated), `remote`, fixed `reason`. Authorization headers, tokens and bodies are never logged. | `logging.level.com.govmesh.security.audit` |

### 4.2 Error handling (`exception/ApiExceptionHandler.java`)

- All errors use a small JSON envelope `{"error":"…"}` (validation adds `fields`). Handlers write the envelope directly to the servlet response, so content negotiation cannot replace an error with an empty 406 body or a 500.
- `IllegalArgumentException` → 400 (task type validation returns the fixed text `Unsupported taskType`, not Java enum internals); validation → 400; malformed JSON → 400 `Malformed request body`; bad parameter/header types → 400 `Invalid parameter`; missing header/parameter → 400; unknown workflow/benchmark → 404 `Resource not found` (including SSE requests with `Accept: text/event-stream`); unknown route → 404 `Not found`; wrong method → 405; unsupported `Accept` → 406 `Not acceptable` (JSON); wrong media type → 415; capacity/lease → 429; idempotency conflict → 409; unexpected → 500 `Internal server error` (details logged server-side only, stack traces disabled in configuration). Client disconnects on async/SSE streams are ignored without logging an error.
- `server.error.include-stacktrace/message/binding-errors/exception=never` and production `server.error.whitelabel.enabled=false`.

### 4.3 Provider integration (`provider/ProviderHttpClient.java`)

- Fixed HTTPS endpoints for OpenAI and Gemini; fixed loopback HTTP for Ollama. No user-controlled URLs (no SSRF surface).
- Response bodies are read as bounded streams (≤262 144 bytes, declared `Content-Length` checked first) so a compromised or malfunctioning provider cannot force unbounded memory allocation.
- Provider API keys stay server-side and are only placed in the outbound `Authorization` header; non-2xx responses become `Provider HTTP <code>` without echoing provider bodies.

### 4.4 Isolated verification (`verification/Verifier.java`)

| Control | Setting |
| --- | --- |
| Runtime | `docker run --rm --pull never` using a pre-pulled image (`eclipse-temurin:21-jdk`); no host execution fallback |
| Network | `--network none` |
| Filesystem | `--read-only` root, `/src` bind-mounted read-only, only `/tmp` is writable: `--tmpfs /tmp:rw,noexec,nosuid,nodev,size=32m` |
| Privileges | `--user 10001:10001`, `--cap-drop ALL`, `--security-opt no-new-privileges` |
| Resource limits | `--pids-limit 64`, `--memory 256m`, `--cpus 1`, `--ulimit nofile=256:256` |
| Output / time | Host-side output file capped at 16 384 bytes (boundary fixed), hard timeout ≤20 s, force-kill plus `docker rm -f` on expiry; output read back capped at 2 000 bytes |
| Source policy (defense-in-depth only) | ≤24 000 chars; markdown fences stripped; deny-list blocks `System`, `Runtime`, `ProcessBuilder`, `ClassLoader`, `Check`, `Thread`, `Class`, `Unsafe`, `MethodHandles`, `ScriptEngine`, sockets, URLs/URIs, file I/O types, `native`, reflection, `javax.script`, `java.nio.file`, `jdk.internal`, `sun.misc` |
| Config | `govmesh.docker` (`ENABLE_DOCKER_VERIFY`, default true), `govmesh.docker-command` (`DOCKER_COMMAND`, default `docker`) |
| Outcomes | `PASS`, `FAIL`, `UNKNOWN` (isolation disabled / insufficient time), `VERIFIER_ERROR` (container unavailable, timeout, output limit) — verifier outages are never counted as model errors |

> The deny-list is not a security boundary; the container is. The container is not a formally verified sandbox — see RES-04.

### 4.5 Application, data and concurrency controls (pre-existing, verified during review)

- All SQL in `WorkflowRepository` is parameterized; schema is created only through versioned Flyway migrations.
- `WorkflowPersistenceService` transactions wrap short state transitions only; external provider calls and container execution run outside transactions (`WorkflowExecutionService`).
- Durable queue mutex (`execution_mutex` row `FOR UPDATE`) serializes enqueue, claim and model initialization; one active workflow across instances; queue capacity 8; SSE capacity 8 per instance with 180 s timeout; heartbeat every ~10 s.
- Claim lease (5 minutes) fences mutations via `owns(... FOR UPDATE)`; expired claims become `INTERRUPTED`, reserved tokens are charged conservatively, and paid calls are never replayed automatically.
- Token budgets: trailing-window token cap (`maxTokens` ≤100 000), reservation = prompt bytes + 800 + 512 output cap, reconciliation with actual/unknown usage; attempts capped at 3; `ATTEMPTED` quality updates only for `PASS`/`FAIL`.
- Idempotency: `Idempotency-Key` required (≤100 chars), identical key + identical contract returns the same workflow, different contract returns 409.
- Offline privacy mode filters candidates to local models before any network-capable adapter can be selected; cloud models disabled unless `ENABLE_CLOUD_MODELS=true` and credentials exist; cloud models are never selected in `OFFLINE` mode.
- `.gitignore` excludes `config/db-local.properties`, logs, `target/` and `.idea/`; `configure-local-db.ps1` restricts ACLs to the current user; `start-global.ps1` prompts with hidden input and removes `DB_PASSWORD` from the environment in `finally`.

---

## 5. Threat model (STRIDE)

| Threat | Example against GovMesh | Controls | Residual |
| --- | --- | --- | --- |
| **Spoofing** | Stolen/guessed bearer token; remote client reaching loopback-only dev server; DNS rebinding via malicious web page to `localhost:8091`; `Host` header tricks | ≥32-char token required in production; SHA-256 constant-time compare; loopback-only default bind; loopback `Host` pinning when unauthenticated | Shared single token has no per-user identity or expiry (RES-01) |
| **Tampering** | SQL injection through task fields; idempotency key reuse with altered payload; oversized/malformed JSON; parameter smuggling | Parameterized SQL; contract equality check → 409; strict bean validation + 16 KiB bounded body + JSON media type; canonical path guard | DB administrator / host compromise out of scope (RES-06, RES-07) |
| **Repudiation** | Caller denies submitting a task or cancellation; operator denies changing configuration | Append-only workflow trace (`execution_events`) with monotonic IDs, attempts, verification evidence, budget ledger; security audit log for denied requests | Audit logs are local files/stdout, not centralized or tamper-evident (RES-07) |
| **Information disclosure** | Stack traces / enum internals in error responses; token or keys in logs; provider error bodies echoed; browser caching API data; provider response memory dump | Sanitized JSON error envelope; no secret/body logging; provider bodies not echoed; `Cache-Control: no-store`; CSP `default-src 'none'`; bounded provider reads | Prompts/code/evidence stored plaintext in DB; data governance is an owner responsibility (RES-08, RES-12) |
| **Denial of service** | Flood of submissions or polls; huge or chunked request bodies; queue / SSE / workflow starvation; huge provider response; generated code fork bomb, infinite loop or output flood | 16 KiB real body cap; per-client general/mutation rate limits; queue cap 8; SSE cap 8; single active workflow; lease; provider 256 KiB cap; container pids/memory/CPU/time/output limits | Rate limiter and SSE caps are per instance; behind a proxy all clients share one key unless gateway limits are added (RES-03, RES-10) |
| **Elevation of privilege** | Generated Java escapes verifier and reads secrets, reaches network, or writes host; path-variant auth bypass (`/api;/workflows`, `//api//…`); container escapes to host Docker daemon | No network, read-only rootfs, non-root, cap-drop ALL, no-new-privileges, pids/memory/CPU limits, `javac -proc:none`, output cap; default-deny canonical-path filter; Docker socket is never mounted into any container | JVM/container sandbox is not formally verified; the API host can invoke the Docker daemon, so host compromise equals container-host compromise (RES-04) |

---

## 6. Findings and remediation register

Severity scale: **Critical** (immediate remote compromise), **High** (auth bypass, code execution, major data exposure), **Medium** (defense gap requiring preconditions), **Low** (hardening / best practice).

### 6.1 Remediated in this change set

| ID | Area (OWASP 2021) | Severity | Finding | Remediation | Verification |
| --- | --- | --- | --- | --- | --- |
| SEC-01 | Security misconfiguration (A05) | Medium | Responses lacked CSP, frame-ancestors, Referrer-Policy, Permissions-Policy, CORP/COOP and HSTS; browsers could cache or frame API responses. | Added full header set in `ApiSecurityFilter`; HSTS enabled in production profile. | `ApiSecurityFilterTest.loopbackWithoutTokenPassesWithSecurityHeaders`, `hstsOnlyWhenEnabled`; `SecurityIntegrationTest.healthCarriesSecurityHeadersWithoutAuth`; `BearerTokenIntegrationTest`; Postman "Security headers on health". |
| SEC-02 | Identification & auth failures (A07) | Low | Bearer token compared with `MessageDigest.isEqual` on raw variable-length bytes (length-dependent early exit and token length leakage). | Compare fixed-length SHA-256 digests of token and presented value. | `ApiSecurityFilterTest.bearerTokenRequiredWhenConfigured` (exact-char mismatch rejected), `BearerTokenIntegrationTest`. |
| SEC-03 | Broken access control (A01) | High (local mode) | With no token configured, only `remoteAddr` was checked; a malicious web page could use DNS rebinding (attacker `Host` resolving to 127.0.0.1) to reach the local API. | Require a loopback `Host` header (localhost / 127.x / [::1]) whenever no token is configured; remote clients still require a token. | `ApiSecurityFilterTest.dnsRebindingHostRejectedWithoutToken`, `loopbackValuesRecognized`. |
| SEC-04 | Broken access control (A01) | Medium | No `Origin` validation: any website could issue cross-origin requests to the local/authenticated API (no CORS headers were returned, but state-changing POSTs could still execute). | Same-origin comparison plus optional allowlist (`govmesh.allowed-origins`); reject `Origin: null` and unparseable values; non-browser clients without `Origin` unaffected. | `ApiSecurityFilterTest.crossOriginRequestsBlockedUnlessSameOriginOrAllowlisted`; `SecurityIntegrationTest.crossOriginRequestRejectedUnlessSameOrigin`; Postman "Cross-origin request blocked". |
| SEC-05 | Security misconfiguration / DoS (A05) | Medium | 16 KiB limit trusted `Content-Length` for POST; chunked bodies got 411 instead of being bounded; non-JSON bodies and non-identity `Content-Encoding` were not rejected at the edge. | Bounded streamed body read (≤16 384 bytes) for all mutating requests regardless of headers; replay wrapper; 413 for overflow; 415 for non-JSON non-empty bodies and unsupported encodings; empty-body POST still allowed. | `ApiSecurityFilterTest.oversizedDeclaredBodyRejected`, `oversizedChunkedBodyWithoutContentLengthRejected`, `chunkedJsonBodyWithinLimitIsReplayedToChain`, `nonJsonEncodedAndEmptyBodiesHandled`; `SecurityIntegrationTest.oversizedBodyReturns413`, `nonJsonBodyReturns415`; Postman 413/415 checks. |
| SEC-06 | Identification & auth failures / DoS (A07) | Medium | No API rate limiting: credential guessing, polling floods and submission spam were unbounded. | Per-client fixed-window limiter (general 240/min, mutations 60/min by default), `429` + `Retry-After`, bounded 10 000-client table, fail-closed on table overflow, health exempt. | `RateLimiterTest` (5), `ApiSecurityFilterTest.rateLimitExceededReturns429WithRetryAfter`, `RateLimitIntegrationTest.thirdRequestIsThrottledWithRetryAfter`. |
| SEC-07 | Security misconfiguration / vulnerable design (A05) | Medium | Errors could leak internals: `TaskContract.valueOf` exposed Java enum/package names; malformed JSON, type mismatches, unknown routes and wrong methods produced default Spring error bodies instead of the API error contract; unsupported `Accept` types returned an empty 406 and SSE `Accept` on an unknown workflow hit the catch-all 500. | Added `TaskContract.require` with fixed message; expanded `ApiExceptionHandler` (400/404/405/406/415/catch-all 500, sanitized messages, committed-response guard) and write the JSON envelope directly to the response; disabled stack traces, messages, binding errors and whitelabel in configuration. | `SecurityIntegrationTest.malformedJsonReturnsSanitized400`, `unsupportedTaskTypeReturnsSafeMessage`, `unknownRouteAndWrongMethodReturnJsonErrors`, `invalidEventCursorReturnsSanitized400`, `eventStreamClientsStillGetJsonErrors`, `unsupportedAcceptTypeReturnsJson406`; `WorkflowApiIntegrationTest.invalidRequestsReturnSanitizedJsonErrors`; Postman malformed-JSON/404/405/406 checks. |
| SEC-08 | Broken access control (A01) | High (latent) | Filter guarded only URIs starting with `/api/`; servlet containers/Spring match paths ignoring matrix parameters and duplicate slashes (`/api;/workflows`, `//api//workflows`), so crafted paths could reach controllers without auth/rate-limit checks (in token-less local mode this combined with loopback; in token mode it was an auth bypass). | Default-deny guard for every request; canonicalization strips segment matrix parameters and collapses duplicate slashes before the single `/api/health` exemption; everything else requires token (or loopback + loopback Host). | `ApiSecurityFilterTest.pathVariantsCannotBypassToken`; `BearerTokenIntegrationTest.tokenProtectedApiAndHealthExemption`. |
| SEC-09 | Vulnerable design / resource exhaustion | Medium | `ProviderHttpClient` buffered the entire provider response (`BodyHandlers.ofString()`) before checking the 256 KiB limit; a hostile/compromised provider endpoint could exhaust heap. | Streamed `ofInputStream()` read capped at 262 144 bytes (+1 detection), early `Content-Length` rejection; non-2xx bodies closed without reading. | `ProviderHttpClientTest` (4 tests: small, declared-large, unbounded streamed-large, non-2xx). |
| SEC-10 | Vulnerable/outdated components & sandbox hardening | Low–Medium | Verifier gaps: output-limit polling used `<` (boundary could fall through on exactly 16 384 bytes), `/tmp` tmpfs lacked `noexec/nosuid/nodev`, no file-descriptor ulimit, narrow deny-list, Docker CLI path not configurable. | Fixed boundary (`<=`), added `noexec,nosuid,nodev` tmpfs flags and `--ulimit nofile=256:256`, expanded deny-list (threads, reflection, sockets, file I/O, native, etc.), `govmesh.docker-command` / `DOCKER_COMMAND`. | `VerifierTest` (6 tests); manual Docker probe: valid reference candidate **PASS 8/8** with new flags; isolation probe: network and `/src` writes blocked. |
| SEC-11 | Security logging & monitoring failures (A09) | Medium | Rejected requests left no dedicated audit record, complicating detection of token guessing, Origin probing and flooding. | Added WARN audit events on logger `com.govmesh.security.audit` with status, method, sanitized path, remote address and fixed reason; verified in production-mode run log. | `ApiSecurityFilter` reject path; observed audit lines during production-mode verification and tests. |
| SEC-12 | Security governance / assurance | Medium | No consolidated security assessment, threat model, control matrix or security regression coverage. | This document plus 62 new automated tests (41 security/hardening + 21 completion-pass) and 23 new Postman checks (7 security + 15 validation/edge cases + completion replay), with the database guide in `docs/DATABASE.md`. | `mvn clean test` → 72/72; newman and Postman Collection Runner → 69 collection items, 0 failures (Postman Runner: 134 tests passed / 0 failed). |

### 6.2 Considered and found not applicable / already safe

| Risk | Result |
| --- | --- |
| SQL injection | All repository statements use `?` bind parameters; no dynamic SQL construction or user-controlled ORDER BY/table names. |
| XXE / XML parsing | API consumes JSON only; no XML parser configured. |
| SSRF | Outbound URLs are constants (provider HTTPS hosts, loopback Ollama); no endpoint accepts user-supplied URLs. |
| CSRF | No cookies or session state; authentication is an explicit bearer header, and cross-origin `Origin` values are rejected. |
| Unsafe deserialization | Jackson binds to closed Java records; default typing is not enabled. |
| Template / expression injection | No template engine or expression evaluator is present. |
| Host path traversal from workflow ID | Workflow IDs are only used as SQL bind parameters and JSON values; verifier filenames are fixed (`Candidate.java`, `Check.java`, `result.log`). |
| Actuator / management endpoints | Spring Boot Actuator is not a dependency; no extra management port or endpoint exists. |
| Secrets in VCS | `config/` and `*.log`, `.env`, `application-local.properties` are ignored; provider keys and API token are env-only. |

---

## 7. OWASP Top 10:2021 mapping

| Category | Status | Notes |
| --- | --- | --- |
| A01 Broken Access Control | **Improved — residual** | Default-deny canonical path guard, loopback/Host pinning, Origin guard, single-token auth. Per-user RBAC/tenancy not implemented (RES-01). |
| A02 Cryptographic Failures | **Partial** | HSTS in production; no in-app TLS (proxy responsibility, RES-02); data at rest relies on disk/DB encryption (RES-08); SHA-256 used only for token digest comparison, not as password storage. |
| A03 Injection | **Controlled** | Parameterized SQL only; JSON-only inputs; no command shell with user input; container exec arguments are fixed (only generated temp path and random container name are variable). |
| A04 Insecure Design | **Improved — residual** | Budgets, attempt caps, bounded queue/SSE, leases, independent verification, fail-closed limits. Residual business-logic/abuse risks are single-tenant assumptions (RES-01) and per-instance capacity (RES-03/10). |
| A05 Security Misconfiguration | **Improved — partial** | Hardened headers, sanitized errors, bounded bodies, no actuator/whitelabel in production. Deployment hardening (proxy, TLS, network) remains an owner task (§10). |
| A06 Vulnerable and Outdated Components | **Partial** | Versions come from Spring Boot 3.5.7 BOM; no live SCA/SBOM in the build (RES-05). |
| A07 Identification and Authentication Failures | **Partial** | Strong random bearer token required in production, constant-time digest comparison, rate-limited guessing. No MFA/SSO/user accounts/token rotation (RES-01). |
| A08 Software and Data Integrity Failures | **Partial** | Flyway-versioned schema, idempotency, lease fencing, fixture labeling. No artifact signing, SBOM attestation or image digest pinning (RES-04/05). |
| A09 Security Logging and Monitoring Failures | **Partial** | Append-only workflow events in DB, dedicated security audit logger for denials. No centralization, alerting, retention or tamper-evidence (RES-07). |
| A10 Server-Side Request Forgery (SSRF) | **Controlled** | No user-controlled outbound URLs; provider endpoints constant; cloud calls opt-in. |

---

## 8. ASVS 4.0.3-aligned control checklist (selected, informal)

Status legend: **Meets** (implemented and tested), **Partial** (implemented with documented gap), **N/A** (not applicable to this architecture), **Gap** (owner action required).

| Chapter | Control area | Status | Evidence / gap |
| --- | --- | --- | --- |
| V1 Architecture | Secure design, threat model, trust boundaries | Partial | Threat model §5; independent review is RES-09 |
| V2 Authentication | Strong token requirement, secure comparison, brute-force protection | Partial | Token ≥32 chars, constant-time digest compare, mutation/general rate limits; no users/MFA/rotation (RES-01) |
| V3 Session Management | Cookie/session security | N/A | Stateless bearer token; no cookies or server sessions |
| V4 Access Control | Default deny, path canonicalization, Origin/Host checks | Partial | Filter tests; per-user authorization/tenancy is RES-01 |
| V5 Validation & Sanitization | Schema validation, body/media limits, error handling | Meets | Bean validation, 16 KiB real cap, JSON-only bodies, sanitized errors |
| V7 Error Handling & Logging | No internals in errors, audit events, no secrets in logs | Partial | Error contract tests; audit logger verified; no SIEM/retention (RES-07) |
| V8 Data Protection | Cache-control, data-at-rest protection, retention | Partial | `no-store`, no secrets persisted; plaintext task/code data (RES-08) |
| V9 Communications | TLS, HSTS | Partial | HSTS in production profile; TLS terminated at proxy (RES-02) |
| V10 Malicious Code | Sandboxed execution, resource limits, no host execution | Partial | Docker flags verified by probe; formal sandbox assurance/pen test is RES-04/09 |
| V11 Business Logic | Budget/attempt/queue caps, idempotency, anti-replay | Meets | `ResourceBudgetServiceTest`, `WorkflowPersistenceServiceTest`, Postman caps/conflict tests |
| V12 Files & Resources | No user-controlled paths, bounded uploads/temp files | Meets | Fixed verifier filenames; 16 KiB request cap; temp dir cleanup |
| V13 API & Web Services | Consistent JSON errors, method/media enforcement, rate limiting, no CORS exposure | Partial | Error/handler tests; rate limiter per instance (RES-03) |
| V14 Configuration | Secrets out of source, production fail-fast, least-privilege defaults | Partial | Env-only secrets, loopback bind, token startup check; secret manager is RES-06 |

---

## 9. Residual risks (accepted / owner action required)

| ID | Residual risk | Likelihood / Impact | Current mitigation | Required before public / multi-tenant production |
| --- | --- | --- | --- | --- |
| RES-01 | **Single shared bearer token; no users, RBAC, tenancy, expiry or revocation.** Anyone with the token can read all workflows and submit/cancel anything. | Medium / High | 32+ char random token, constant-time digest check, rate-limited guessing, no token logging, no URL/cookie transport | Integrate OIDC/OAuth 2.0 resource server (or trusted API gateway), per-tenant authorization on workflow IDs, scoped roles (submit/read/admin), short-lived tokens and a rotation/revocation runbook |
| RES-02 | **No TLS in the application.** Plain HTTP on loopback; TLS must be terminated upstream. | Medium / High | Loopback bind by default; HSTS enabled in production profile; `server.forward-headers-strategy=none` prevents spoofed forwarded headers | Reverse proxy with TLS 1.2+/1.3, secure cipher policy, certificate lifecycle, private network path to backend, and `GOVMESH_ALLOWED_ORIGINS` if browser Origin differs from backend scheme/host |
| RES-03 | **Rate limits are in-memory, per instance, keyed by socket address.** Behind a proxy all traffic shares the proxy's address; several instances multiply limits. | High / Medium | Bounded map, conservative defaults, 8-slot queue and SSE caps as backstops | Gateway / WAF / Redis-backed distributed rate limiting, explicit trusted-proxy client-IP policy, per-token quotas, alerting on 429 and 401 spikes |
| RES-04 | **Verifier sandbox is not formally verified.** Generated Java executes inside Docker containers controlled by the API host's Docker daemon; a JVM/container escape or daemon compromise reaches the host. Deny-list is bypassable and is not the boundary. | Low–Medium / Critical | Hardened Docker flags, no network, read-only rootfs, non-root, cap-drop, resource/time/output bounds, `--pull never`, no Docker socket inside containers, demo never executes real code | Dedicated runner host(s), rootless Docker or microVM/gVisor isolation with seccomp/AppArmor, digest-pinned image, image scanning, egress-restricted separate network, and an independent sandbox-escape / red-team assessment |
| RES-05 | **No SCA / SBOM / signing in build.** Dependency vulnerabilities could go unnoticed; JAR is unsigned. | Medium / Medium | Versions pinned by Spring Boot BOM; minimal dependency set (§12) | CI pipeline with OWASP Dependency-Check/Dependabot/Renovate, SBOM generation, artifact/image signing (Sigstore), reproducible builds, Maven wrapper with checksum verification |
| RES-06 | **Secrets in environment variables or git-ignored local file.** No secret manager, rotation or audit. The local `config/db-local.properties` contains a password (ACL restricted to the user). | Medium / High | Git-ignored + ACL-restricted file, env-only provider/token, no secret logging, `start-global.ps1` clears `DB_PASSWORD` | Vault/cloud secret manager, short-lived DB credentials, documented rotation, workstation key hygiene (rotate local DB password if ever shared) |
| RES-07 | **No centralized, tamper-evident audit/monitoring.** Security audit events go to the application log; workflow events live in the same DB; no alerting, retention or backup policy. | Medium / Medium | Dedicated `com.govmesh.security.audit` events, append-only workflow event log, Flyway-managed schema | Ship logs to SIEM with retention/locking, alert rules (401/403/413/429/5xx, lease expiry), DB backups and restore drills, metrics dashboards |
| RES-08 | **Data at rest is plaintext** (prompts, generated code, evidence) and there is no retention/deletion workflow. | Medium / Medium | Loopback DB, least-privilege DB role (deployment), no secrets in stored rows, DB not publicly exposed | Storage/DB encryption, key management, retention schedule, deletion/export API, access reviews, classification of any sensitive prompts |
| RES-09 | **No independent security testing or certification.** This assessment is internal and AI-assisted. | — / High | 72 automated tests, 7 Postman security checks + 15 validation/edge-case checks + completion replay check, live + production-mode runtime verification | Independent penetration test, threat-model review workshop, secure SDLC sign-off before public exposure; repeat at least annually and on major changes |
| RES-10 | **Availability / scaling limits.** Single active workflow per database by design; DB is a single point of failure; SSE capacity 8 per instance. | Medium / Medium | Queue cap, lease expiry handling, H2 demo isolation, explicit capacity errors (429) | HA PostgreSQL, multi-instance deployment with identical model/provider config and synchronized clocks (see README), load testing, timeouts at proxy |
| RES-11 | **No CORS support for a browser dashboard.** `govmesh.allowed-origins` only permits matching Origin values; it does not emit CORS headers. | Low / Low | API designed for same-origin or server-to-server use; non-browser clients unaffected | When a separately hosted React UI is added, define explicit CORS policy (exact origins, methods, `Authorization` header), or serve UI from the same origin behind the same proxy |
| RES-12 | **Cloud provider data flow.** Enabling `ENABLE_CLOUD_MODELS=true` sends prompts and code to OpenAI/Gemini under those providers' terms; local `OFFLINE` mode prevents this. | Low / Medium | Cloud disabled by default; offline privacy filter is enforced in `ModelRouter`; provider keys server-side only | Privacy impact assessment, provider DPAs/retention settings, data-loss-prevention policy, per-tenant policy enforcement if multi-tenant |

---

## 10. Production deployment checklist

### Must complete before any non-loopback deployment

- [ ] Put the backend behind a TLS-terminating reverse proxy; keep `server.address=127.0.0.1` (or a private interface) and publish only the proxy.
- [ ] Supply a random `GOVMESH_API_TOKEN` of ≥32 characters (e.g. 32+ bytes from a CSPRNG) through a secret manager; startup fails otherwise. Rotate on a schedule and after any suspected exposure.
- [ ] Set `DB_URL`, `DB_USER`, `DB_PASSWORD` from the secret manager; use a least-privilege database role limited to the `global` schema (DML + Flyway DDL as appropriate), not a superuser.
- [ ] If browser clients are used behind a proxy, set `GOVMESH_ALLOWED_ORIGINS` to the exact public origin(s); otherwise leave empty.
- [ ] Enforce gateway/WAF rate limits and request body limits (16 KiB) in addition to the application limiter; configure monitoring/alerting on 401/403/413/429 and audit-log events.
- [ ] Run the verifier on a dedicated, hardened runner host with rootless Docker (or stronger isolation), pre-pulled image, and no host secrets mounted or exposed.
- [ ] Protect PostgreSQL with encryption at rest, backups, monitoring and restricted network access.
- [ ] Verify `GET /api/health` from the proxy only; block direct access to the application port from untrusted networks.
- [ ] Establish log retention/centralization (SIEM) and incident-response contacts.

### Recommended hardening roadmap (P1)

- [ ] OIDC/OAuth 2.0 authentication with per-tenant scoping and role separation (reader / operator / admin).
- [ ] Secret manager integration and automated rotation.
- [ ] CI supply-chain gates: SCA, SBOM, image scanning, signed artifacts, dependency update bots.
- [ ] Distributed rate limiting and token-bucket quotas per authenticated principal.
- [ ] Tamper-evident audit export and alerting.
- [ ] Independent penetration test and sandbox-escape assessment; repeat on major architecture changes.
- [ ] Data-retention/deletion controls and encrypted-at-rest verification.

### Configuration reference

| Property | Environment variable | Default | Purpose |
| --- | --- | --- | --- |
| `govmesh.api-token` | `GOVMESH_API_TOKEN` | empty | Bearer token; required ≥32 chars in `production` |
| `govmesh.require-auth` | — | `false` (`true` in `production`) | Fail startup if token missing/short |
| `govmesh.hsts-enabled` | — | `false` (`true` in `production`) | Emit HSTS header |
| `govmesh.allowed-origins` | `GOVMESH_ALLOWED_ORIGINS` | empty | Extra allowed `Origin` values (comma-separated) |
| `govmesh.rate-limit.requests-per-minute` | `GOVMESH_RATE_LIMIT_PER_MINUTE` | `240` | General per-client limit |
| `govmesh.rate-limit.mutations-per-minute` | `GOVMESH_MUTATION_LIMIT_PER_MINUTE` | `60` | Mutating-request limit per client |
| `govmesh.docker` | `ENABLE_DOCKER_VERIFY` | `true` | Require Docker isolation for live verification |
| `govmesh.docker-command` | `DOCKER_COMMAND` | `docker` | Docker CLI path |
| `govmesh.cloud-enabled` | `ENABLE_CLOUD_MODELS` | `false` | Opt-in cloud provider calls |
| `server.address` | `GOVMESH_BIND_ADDRESS` (in `production`) | `127.0.0.1` | Bind address |

---

## 11. Verification evidence (27 December 2026)

### 11.1 Automated test suite — `mvn clean test`

Result: **Tests run: 72, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS**

Re-run from IntelliJ IDEA's Maven tool window during the GUI pass (27 December 2026) with the same 72 / 0 / 0 / 0 result across 13 test classes; the IntelliJ `GovMesh Demo` run configuration then served `http://localhost:8090` for the Postman Collection Runner verification below.

| Test class | Tests | Focus |
| --- | --- | --- |
| `ApiSecurityFilterTest` | 15 | Startup token checks, headers, HSTS, loopback/Host/DNS-rebinding, bearer token, path-variant bypass, Origin guard, body limits (declared + chunked), media-type/encoding, rate limiting |
| `RateLimiterTest` | 5 | General/mutation limits, window reset, `Retry-After`, client-table bound and purge, argument validation |
| `SecurityIntegrationTest` | 11 | MockMvc: headers, Origin, 413, 415, sanitized 400, unsupported task type, JSON 404/405, invalid cursor header, empty POST, SSE clients still receive JSON errors (404/400), unsupported `Accept` → JSON 406 |
| `RateLimitIntegrationTest` | 1 | End-to-end 429 + `Retry-After` against demo context |
| `BearerTokenIntegrationTest` | 1 | Token mode: 401 (missing/wrong), 200 (valid), health exempt, HSTS, default-deny unknown route |
| `ProviderHttpClientTest` | 4 | Small response parse, declared-large rejection, unbounded streamed-large rejection, non-2xx error |
| `VerifierTest` | 6 | Fixture labeling, Docker-disabled/insufficient-time → UNKNOWN, deny-list before Docker, fenced-source normalization, deny-list rules |
| `WorkflowApiIntegrationTest` | 10 | Full HTTP lifecycle on an isolated H2 DB (RANDOM_PORT + real scheduler and SSE): normal completion with `artifact_sha256` = SHA-256(candidate) and budget reconciliation; `FAULT_FIRST` recovery with two hashed attempts; insufficient budget → `PARTIAL`; offline routing excludes cloud models; idempotent replay 202 + changed payload 409; cancellation during an active provider call; controlled comparison (2 models × 2 rounds) with complete summary; SSE history replay, terminal close and high `Last-Event-ID` cursor; unknown workflow/trace/cancel/comparison/events → JSON 404; validation errors, unsupported contract, long idempotency key, bad benchmark inputs, JSON 406, bad cursor 400, 405 |
| `BenchmarkServiceTest` | 6 | Rejects non-local, disabled, duplicate or wrong-count models and unsupported task types; builds the fixed offline single-attempt comparison contract; summary classification and averages over reported values only; incomplete batches; unknown batch → 404 |
| `RecoveryPolicyTest` | 2 | Verifier retry only for `VERIFIER_ERROR` with > 1 s remaining; bounded verification feedback and provider failure feedback |
| Existing: `ModelRouterTest` (4), `ResourceBudgetServiceTest` (2), `WorkflowPersistenceServiceTest` (5, +1 for artifact-hash persistence) | 11 | Routing, budgets, rollback/idempotency/concurrency, candidate + SHA-256 storage |

### 11.2 Postman/Newman demo regression (port 8090, demo profile)

Command: `newman run postman/GovMesh_MVP.postman_collection.json`

Result: **iterations 1, failed 0** across 69 collection items: 47 top-level (46 functional requests + completed-workflow high-cursor SSE replay check) + 7 security checks + 15 validation/edge-case checks. Polling requests repeat until terminal, so executed request/assertion totals vary between runs and servers: the latest newman run executed 122 requests / 176 assertions with 0 failures, and the Postman Collection Runner (GUI) reported **134 tests passed, 0 failed, 0 skipped, 0 errors** (11.1 s). The high-cursor replay check is top-level and runs after `Create normal` + `SSE replay` because Postman's Collection Runner executes folders before top-level requests, whereas newman follows collection order; keeping that check inside the validation folder left `workflowId` empty in the Postman GUI (found and fixed during the GUI pass).

"Security hardening checks" folder (7 requests, all passed): headers on health (200), cross-origin blocked (403), oversized body rejected (413), non-JSON rejected (415), malformed JSON sanitized (400), unknown route JSON (404), method not allowed JSON (405).

Validation and edge cases folder (15 requests, all passed): empty submission lists all field errors (400); unsupported difficulty and privacy mode (400 `Unsupported contract`); prompt > 2000 chars and `maxAttempts` 4 (400 field errors); idempotency key > 100 chars (400); unknown workflow trace/cancel/events and unknown comparison (404); unsupported benchmark task type (400), cloud model in benchmark (400), repetitions 4 and one model (400 field errors); `Accept: application/xml` returns JSON 406.

Completed-workflow replay check (top-level, after `SSE replay`, passed): sends `Last-Event-ID: 999999999` to the completed workflow's event stream and returns only the terminal event (`event:terminal`, `COMPLETED`, no replayed `event:trace` history).

The "Normal result" polling request now also asserts that the attempt is `PASS`, that `artifact_sha256` is 64 lowercase hex characters and equals `CryptoJS.SHA256(candidate)`.

### 11.3 Live profile end-to-end (PostgreSQL 18 + Ollama + Docker, port 8091)

- **Verified pass:** workflow `e11fbd56-ec57-463c-9c4a-2f0769fe897f` — `COMPLETED`, `simulated=false`, 1 attempt, model `ollama-coder`, 265 tokens, 8 027 ms, verifier `PASS — Independent test harness passed 8/8`; Docker ran with the hardened flags (`--ulimit nofile=256:256`, `--tmpfs /tmp:rw,noexec,nosuid,nodev,size=32m`).
- **Genuine failure detection:** workflows `162ed2c9-…` and `07edfae8-…` ended `FAILED` after 2 bounded attempts; independent harness evidence showed real defects (`AssertionError: input=[4, 9, 9, 2] expected=4 actual=9`) because the small local models removed the largest value with `pollLast()` and returned it. Recovery switched models between attempts and stopped at the configured cap; no false PASS was recorded.
- **V3 migration and artifact hash (completion pass):** Flyway applied `V3 - artifact hashes and integrity` to the existing `global` database (now at `v3`). Workflow `03694fe0-b59f-47f5-9513-1b486181acff` completed with 1 attempt, `ollama-coder`, 265 tokens, 9 063 ms, verifier `PASS — Independent test harness passed 8/8`, `simulated=false`; `GET /api/workflows/{id}` returned `artifact_sha256` equal to the independently recomputed SHA-256 of the returned candidate. The unique verification index, new indexes and `budget_ledger_limits` check constraint were confirmed in `pg_indexes`/`pg_constraint`, and integrity queries (duplicate verifications, orphans, budget violations, reserved tokens on terminal workflows) all returned 0. The same checks were run in the pgAdmin 4 Query Tool during the GUI pass (schema tree refreshed to 11 tables; 11-row verification matrix all OK/0).
- Local hardware/Ollama latency observed: 7–22 s per generation; model quality is not claimed.

### 11.4 Production profile checks (port 8092, profiles `live,production`)

| Check | Observed |
| --- | --- |
| Startup without `GOVMESH_API_TOKEN` | Aborted during startup: `IllegalStateException: Configure GOVMESH_API_TOKEN with at least 32 characters` |
| Startup with 64-char random token | Started; `GET /api/health` → 200 `{"status":"UP"}` with `Strict-Transport-Security: max-age=31536000; includeSubDomains`, full CSP and header set |
| `GET /api/models` without token | 401; `WWW-Authenticate: Bearer` (asserted in tests) |
| `GET /api/models` with wrong token | 401 |
| `GET /api/models` with valid bearer token | 200 (4 models) |
| `GET /api/models` valid token + `Origin: https://evil.example` | 403 (`SECURITY_AUDIT … reason=Cross-origin request blocked`) |
| `GET /api/models` valid token + same origin `http://127.0.0.1:8092` | 200 |
| Unknown route without token / with token | 401 (`SECURITY_AUDIT … reason=Unauthorized`) / 404 JSON |
| Completion-pass rebuild: unknown workflow events with `Accept: text/event-stream` | 401 JSON without token; 404 JSON `{"error":"Resource not found"}` with token; bad cursor `Last-Event-ID: abc` → 400 JSON `{"error":"Invalid parameter"}`; `Accept: application/xml` on `/api/models` → 406 JSON `{"error":"Not acceptable"}` |

### 11.5 Docker sandbox isolation probe (manual)

Same flags as `Verifier`; probe candidate attempted socket connect, write to `/src`, write to `/tmp`:

```
NETWORK_BLOCKED:SocketException
READONLY_BLOCKED:FileSystemException
TMP_WRITE_OK
uid=10001(10001) gid=10001(10001) groups=10001(10001)
exit: 0
```

Reference candidate under the same flags: `PASS 8/8`.

---

## 12. Dependency inventory (runtime, from `mvn dependency:tree`)

| Artifact | Version | Role |
| --- | --- | --- |
| `org.springframework.boot:spring-boot-starter-parent` / starters (web, jdbc, validation, logging, json, tomcat) | 3.5.7 | Application framework |
| `org.apache.tomcat.embed:tomcat-embed-core` | 10.1.48 | Embedded servlet container |
| `com.fasterxml.jackson.core:jackson-databind` | 2.19.2 | JSON |
| `org.postgresql:postgresql` | 42.7.8 | PostgreSQL JDBC driver |
| `com.h2database:h2` | 2.3.232 | Demo in-memory DB (demo profile only) |
| `org.flywaydb:flyway-core`, `flyway-database-postgresql` | 11.7.2 | Schema migrations |
| `org.springframework.boot:spring-boot-starter-test` (test scope) | 3.5.7 | JUnit 5, Mockito, AssertJ, MockMvc, JsonPath |

No live CVE scan was performed (RES-05). The Docker runtime image `eclipse-temurin:21-jdk` is pre-pulled locally and run with `--pull never`.

**Compatibility observation (not a vulnerability).** During the live-profile verification Flyway 11.7.2 logged: *"PostgreSQL 18.6 is newer than this version of Flyway and support has not been tested. The latest supported version of PostgreSQL is 17."* Migrations `V1`, `V2` and `V3` applied cleanly and all live tests passed on 18.6, but production deployments should either pin PostgreSQL 17 or track a Flyway release that officially supports 18 (covered by the dependency-update work in RES-05).

---

## 13. Sign-off

| Role | Name | Decision | Date |
| --- | --- | --- | --- |
| Engineering owner | ____________________ | Assessment reviewed; SEC-01…SEC-12 accepted as remediated | |
| Security reviewer (independent) | ____________________ | **Pending — RES-09** | |
| System owner / risk acceptor | ____________________ | Residual risks RES-01…RES-12 accepted for intended environment | |

Next review triggers: any exposure beyond loopback, addition of a browser UI or user accounts, enabling cloud providers, changing the verifier sandbox, or at latest 12 months after sign-off.
