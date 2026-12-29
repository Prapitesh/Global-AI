# GovMesh AI — Database Guide

| Item | Value |
| --- | --- |
| Schema owner | Flyway migrations in `src/main/resources/db/migration` |
| Live / default profile | PostgreSQL 18.6 database `global` on `localhost:5432` (JDBC driver 42.7.8, Flyway 11.7.2) |
| Demo / test profile | H2 2.3.232 in-memory, `MODE=PostgreSQL` (`jdbc:h2:mem:govmesh;DB_CLOSE_DELAY=-1`) |
| Schema history | Migrations V1 through V6 in `src/main/resources/db/migration` |
| Data access | Spring `JdbcTemplate` with bind parameters only (`WorkflowRepository`); no JPA/Hibernate, no dynamic SQL |
| Transactions | Short `@Transactional` methods in `WorkflowPersistenceService`; external provider HTTP calls and Docker verification run outside transactions |

The same migrations run on PostgreSQL and H2 (demo/tests), so both engines share one schema and one set of invariants. The demo database is in-memory and disappears when the demo process stops; PostgreSQL persists across restarts.

---

## 1. Migrations

| Version | File | Summary |
| --- | --- | --- |
| V1 | `V1__govmesh.sql` | Creates `model_registry`, `model_profiles`, `workflows`, `task_contracts`, `attempts`, `budget_ledger`, `verification_results`, `execution_events`, `benchmark_runs`. Primary keys, `workflows.idem_key` unique, `attempts(workflow_id, attempt_no)` unique, foreign keys. |
| V2 | `V2__durable_queue_and_benchmarks.sql` | Adds `execution_mutex` (single row `id=1` used as the queue row lock) and workflow columns `worker_id`, `lease_until`, `forced_model`, `benchmark_batch`, `benchmark_case`, `benchmark_order`. Adds queue/batch/event-cursor indexes. Marks V1 in-flight rows `INTERRUPTED` (frozen paid calls are not replayed) and moves any reserved budget to consumed. |
| V3 | `V3__artifact_hashes_and_integrity.sql` | Adds `attempts.artifact_sha256 VARCHAR(64)`; unique index `verification_results_attempt_idx(attempt_id)`; indexes `attempts_model_idx(model_id)`, `benchmark_runs_created_idx(created_at)`, `benchmark_runs_model_idx(model_id, task_type)`; check constraint `budget_ledger_limits` (`max_tokens > 0`, `reserved >= 0`, `consumed >= 0`). |
| V4 | `V4__bounded_review_agent.sql` | Adds `task_contracts.orchestration_mode` with `SINGLE_MODEL` default and creates `workflow_agent_calls` for separately persisted reviewer calls, statuses, token use, latency, and bounded review evidence. |
| V5 | `V5__usage_split_and_estimated_cost.sql` | Adds separate provider-reported input/output token counts, optional dated estimated USD cost, and price date to generation, reviewer, and benchmark evidence. |
| V6 | `V6__workflow_owner.sql` | Adds an owner subject to workflows, an owner/time index, and a workflow link plus index for benchmark history. Existing rows migrate as `legacy`. |

**Upgrade rules**

- Migrations are forward-only. Never edit a migration that has already been applied anywhere — Flyway records checksums in `flyway_schema_history` and refuses to start on a mismatch. Add a new versioned migration instead.
- V2 is not backward compatible with V1 binaries: stop every V1 process before upgrading and never run a V1 jar against the upgraded database (it does not know about queue ownership/leases).
- V3 is additive and works on a populated database. Attempts created before V3 keep `artifact_sha256 = NULL`; every candidate generated after V3 is hashed.
- V4 is additive. Existing contracts receive `SINGLE_MODEL`; reviewer calls are stored independently from generation attempts and verification results.
- V5 keeps usage splits and estimates nullable; missing provider usage or missing price configuration stays unknown, not zero.
- V6 keeps existing workflow ownership as `legacy`; new credential subjects see only their own workflow and batch details unless assigned `ADMIN`.
- Back up before upgrading. For a local refresh of the demo data, stop the live process and recreate the database; for PostgreSQL use `pg_dump`/`pg_restore` (see §8).
- `spring.flyway.enabled=true` in `application.properties`; migrations run at startup for both profiles.

Check current state:

```sql
SELECT installed_rank, version, description, script, checksum, success, installed_on
FROM flyway_schema_history ORDER BY installed_rank;
```

Expected on the current build: versions `1` through `6`, all `success = true`.

---

## 2. Tables

### `model_registry` — configured models
Seeded/updated at startup by `WorkflowPersistenceService.initialize` from `ModelGateway.models()`.

| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(40)` PK | Stable alias: `ollama`, `ollama-coder`, `openai`, `gemini` |
| `provider` | `VARCHAR(40)` NOT NULL | Adapter/provider family |
| `model_name` | `VARCHAR(150)` NOT NULL | Actual model identifier sent to the provider |
| `local_model` | `BOOLEAN` NOT NULL | `true` for Ollama models; cloud models are excluded from `OFFLINE` tasks and from benchmark comparisons |

Startup refuses to rename a model while any workflow is pending (`Cannot change model while workflows are pending`); renaming deletes and re-seeds that model's profiles.

### `model_profiles` — routing statistics
| Column | Type | Notes |
| --- | --- | --- |
| `model_id` | `VARCHAR(40)` FK → `model_registry.id` | Part of PK |
| `difficulty` | `VARCHAR(20)` | Part of PK; `EASY`, `MEDIUM` |
| `samples` | `INT` NOT NULL DEFAULT 0 | Verified attempts (`PASS`/`FAIL`) |
| `passed` | `INT` NOT NULL DEFAULT 0 | Passing verifications |
| `completed` | `INT` NOT NULL DEFAULT 0 | Successful provider calls |
| `calls` | `INT` NOT NULL DEFAULT 0 | All provider calls incl. failures |
| `latency_ms` | `BIGINT` NOT NULL DEFAULT 0 | Cumulative provider latency for completed calls |

`PRIMARY KEY(model_id, difficulty)`. Counters are updated with relative SQL updates (`calls = calls + 1`).

### `workflows` — task lifecycle root
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(36)` PK | UUID |
| `idem_key` | `VARCHAR(100)` NOT NULL UNIQUE | `Idempotency-Key` for submitted workflows; synthetic `benchmark-<uuid>` for benchmark trials |
| `status` | `VARCHAR(30)` NOT NULL | See §4 |
| `created_at` | `TIMESTAMP` DEFAULT CURRENT_TIMESTAMP | Deadline base for ordinary tasks |
| `cancelled` | `BOOLEAN` NOT NULL DEFAULT FALSE | Cancellation requested flag |
| `result_text` | `TEXT` | Final result text, or the failure/partial/cancel message |
| `worker_id` | `VARCHAR(36)` | Owning instance UUID while claimed (V2) |
| `lease_until` | `TIMESTAMP` | Claim lease expiry; 5 minutes from claim (V2) |
| `forced_model` | `VARCHAR(40)` | Benchmark trial model override (V2) |
| `benchmark_batch` | `VARCHAR(36)` | Comparison id grouping trials (V2) |
| `benchmark_case` | `INT` | Repetition round 1..3 (V2) |
| `benchmark_order` | `INT` | Position within the round; alternated order (V2) |
| `owner_id` | `VARCHAR(64)` NOT NULL DEFAULT `legacy` | Authenticated credential subject; legacy workflows remain administrator-visible (V6) |

### `task_contracts` — immutable submitted contract
One row per workflow, written in the same transaction as the workflow.

| Column | Type | Notes |
| --- | --- | --- |
| `workflow_id` | `VARCHAR(36)` PK FK → `workflows.id` | 1:1 with workflow |
| `task_type` | `VARCHAR(40)` | `JAVA_SECOND_LARGEST`, `JAVA_PALINDROME`, `JAVA_ARRAY_SUM`, `JAVA_BALANCED_DELIMITERS`, `JAVA_ROTATE_RIGHT`, `JAVA_RUN_LENGTH_ENCODE` |
| `difficulty` | `VARCHAR(20)` | `EASY`, `MEDIUM` |
| `preference` | `VARCHAR(20)` | `QUALITY`, `SPEED`, `ECONOMY` |
| `privacy_mode` | `VARCHAR(20)` | `OFFLINE`, `ANY` |
| `prompt` | `TEXT` | Validated ≤ 2000 characters at the API |
| `max_tokens` | `INT` | 1..100000 |
| `max_attempts` | `INT` | 1..3 |
| `timeout_ms` | `INT` | 1000..120000 |
| `orchestration_mode` | `VARCHAR(32)` | V4; `SINGLE_MODEL` by default, or `REVIEW_ON_FAILURE` |

### `attempts` — provider attempts and generated artifacts
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(36)` PK | UUID |
| `workflow_id` | `VARCHAR(36)` FK → `workflows.id` | |
| `attempt_no` | `INT` | 1-based; `UNIQUE(workflow_id, attempt_no)` |
| `model_id` | `VARCHAR(40)` FK → `model_registry.id` | Model that produced (or failed to produce) the candidate |
| `status` | `VARCHAR(30)` | `RUNNING`, `VERIFYING`, `PROVIDER_ERROR`, `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR` |
| `latency_ms` | `BIGINT` | Provider latency, set when a candidate is returned |
| `used_tokens` | `INT` | Reported provider usage; `NULL` when unavailable |
| `candidate` | `TEXT` | Generated Java source (untrusted; never executed in the JVM) |
| `artifact_sha256` | `VARCHAR(64)` | V3. Lowercase hex SHA-256 of `candidate` as UTF-8; `NULL` for legacy pre-V3 rows and for attempts with no candidate (provider error) |

**Artifact hash definition.** `artifact_sha256 = hex(SHA-256(UTF-8 bytes of candidate))`, computed in `WorkflowPersistenceService.providerCompleted` and stored in the same transaction as the candidate. It is exposed as `artifact_sha256` on each attempt in `GET /api/workflows/{id}`. It lets a consumer verify that the persisted/received generated artifact is byte-for-byte the verified candidate. It is an integrity checksum, not a signature.

### `workflow_agent_calls` — bounded reviewer call evidence (V4)
One row per auxiliary agent call; currently the reviewer role is used only after failed verification in `REVIEW_ON_FAILURE` mode and only when a later generation attempt remains.

| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(36)` PK | UUID |
| `workflow_id` | `VARCHAR(36)` FK → `workflows.id` | |
| `role` | `VARCHAR(24)` | `REVIEWER` |
| `model_id` | `VARCHAR(40)` FK → `model_registry.id` | A distinct eligible model from the failed generator |
| `status` | `VARCHAR(24)` | `RUNNING`, `COMPLETED`, or `PROVIDER_ERROR` |
| `latency_ms` | `BIGINT` | Provider latency when available |
| `tokens` | `INT` | Reported usage; `NULL` if unavailable |
| `details` | `TEXT` | Bounded, untrusted reviewer suggestions or sanitized failure notes; not verifier evidence |
| `created_at` | `TIMESTAMP` | Call creation time |

Reviewer requests use the same offline/privacy-aware eligible-model routing, deadline and token budget as workflow generation. Budget is reserved before the external call and reconciled against reported use; when usage is unavailable or the call fails, the reservation is charged conservatively. Reviewer output is passed only as recovery context and never changes the independent verifier's result. Fixture reviewer output is explicitly marked simulated.
Benchmark reviewer token/latency totals remain `NULL` if any contributing reviewer call lacks that metric; partial known usage is not presented as a complete total.

### `budget_ledger` — per-workflow token budget
| Column | Type | Notes |
| --- | --- | --- |
| `workflow_id` | `VARCHAR(36)` PK FK → `workflows.id` | 1:1 with workflow |
| `max_tokens` | `INT` NOT NULL | Copied from the contract |
| `reserved` | `INT` NOT NULL DEFAULT 0 | Tokens currently held by the in-flight attempt |
| `consumed` | `INT` NOT NULL DEFAULT 0 | Reconciled tokens |

`CHECK budget_ledger_limits (max_tokens > 0 AND reserved >= 0 AND consumed >= 0)`.

- Before calling a provider, the executor reserves `utf8Bytes(prompt) + 800 + 512` (`ResourceBudgetService.estimateReservation`); if `consumed + reservation > max_tokens` the workflow stops as `PARTIAL` with no provider call and `consumed` unchanged.
- When usage is reported, `reserved` returns to 0 and `consumed` increases by actual tokens. When usage is unknown (provider failure/lease loss), the full reservation is charged conservatively.
- At terminal transition any remaining `reserved` is added to `consumed` and `reserved` is reset to 0.

### `verification_results` — independent verifier evidence
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(36)` PK | UUID |
| `attempt_id` | `VARCHAR(36)` FK → `attempts.id` | One result per attempt (unique index since V3) |
| `outcome` | `VARCHAR(30)` | `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR` |
| `evidence` | `TEXT` | Sanitized, bounded diagnostic output from the isolated harness |
| `created_at` | `TIMESTAMP` DEFAULT CURRENT_TIMESTAMP | |

A verifier error (`VERIFIER_ERROR`) can be retried within the attempt's remaining time; its result row is inserted once confirmed. Unknown evidence is recorded as `UNKNOWN` and never reported as a pass.

### `execution_events` — append-only workflow event log
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `BIGINT GENERATED BY DEFAULT AS IDENTITY` PK | Monotonic per insert; used as the SSE event id |
| `workflow_id` | `VARCHAR(36)` FK → `workflows.id` | |
| `event_type` | `VARCHAR(40)` | `RECEIVED`, `CLAIMED`, `BENCHMARK`, `ROUTING`, `ROUTED`, `RUNNING`, `PROVIDER_ERROR`, `VERIFICATION`, `RECOVERING`, `CANCEL_REQUEST`, terminal statuses |
| `details` | `TEXT` | Sanitized details |
| `created_at` | `TIMESTAMP` DEFAULT CURRENT_TIMESTAMP | |

`GET /api/workflows/{id}/trace` returns the full ordered list; `GET /api/workflows/{id}/events` streams rows with `id > Last-Event-ID` (at most 100 per poll/batch).

### `benchmark_runs` — live run observation log
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `VARCHAR(36)` PK | UUID |
| `model_id` | `VARCHAR(40)` FK → `model_registry.id` | |
| `task_type` | `VARCHAR(40)` | |
| `outcome` | `VARCHAR(30)` | `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR`, or `PROVIDER_ERROR` (provider call failed; latency/tokens null) |
| `latency_ms` | `BIGINT` | Nullable when no candidate returned |
| `tokens` | `INT` | Nullable when unknown |
| `created_at` | `TIMESTAMP` DEFAULT CURRENT_TIMESTAMP | |

Rows are written only for non-fixture (live) executions, at provider failure and at verification. Demo/fixture runs never populate this table. V5 adds separate input/output usage and optional estimated cost/date; V6 adds `workflow_id` for owner scoping. Older rows without a workflow link remain visible only to admins. The API's benchmark comparison response uses the final generation attempt's outcome, sums reported generation tokens and provider latency across all attempts (null if any attempt's metric is unknown), and reports reviewer-call totals separately. `GET /api/benchmarks` returns recent rows visible to the authenticated owner, or all rows to admins.

### `execution_mutex` — cross-instance queue lock
| Column | Type | Notes |
| --- | --- | --- |
| `id` | `INT` PK | Always exactly one row (`id = 1`), inserted by V2 |

Every queue-sensitive transaction (`initialize`, `enqueue`, `createBatch`, `claimNext`) starts with `SELECT id FROM execution_mutex WHERE id = 1 FOR UPDATE`. This serializes submission, capacity checks, claim selection and expired-lease reaping across all instances sharing the database. Do not delete this row.

---

## 3. Keys, constraints and indexes

| Object | Type | Purpose |
| --- | --- | --- |
| `workflows_idem_key_key` | Unique constraint on `workflows(idem_key)` | Idempotency; identical key + identical contract returns the existing workflow |
| `attempts_workflow_id_attempt_no_key` | Unique constraint on `attempts(workflow_id, attempt_no)` | One row per attempt number |
| `verification_results_attempt_idx` | **Unique** index on `verification_results(attempt_id)` (V3) | One verification result per attempt (DB-enforced) |
| `verification_results_pkey` | PK on `verification_results(id)` | |
| `attempts_model_idx` | Index on `attempts(model_id)` (V3) | Model history lookup |
| `benchmark_runs_created_idx` | Index on `benchmark_runs(created_at)` (V3) | `GET /api/benchmarks` ordering |
| `benchmark_runs_model_idx` | Index on `benchmark_runs(model_id, task_type)` (V3) | Per-model/task observation queries |
| `benchmark_runs_workflow_idx` | Index on `benchmark_runs(workflow_id)` (V6) | Owner-scoped benchmark history |
| `workflow_agent_calls_workflow_idx` | Index on `workflow_agent_calls(workflow_id, created_at)` (V4) | Reviewer evidence lookup |
| `workflows_queue_idx` | Index on `workflows(status, created_at)` | Queue head selection |
| `workflows_batch_idx` | Index on `workflows(benchmark_batch, benchmark_case)` | Comparison trial lookup |
| `execution_events_cursor_idx` | Index on `execution_events(workflow_id, id)` | SSE cursor and trace replay |
| `budget_ledger_limits` | CHECK constraint (V3) | Non-negative budget values, positive cap |

All foreign keys are declarative (`REFERENCES`). Application code does not cascade deletes: workflows are never deleted by the app, so history is retained. Foreign key columns are indexed where the queue/cursor/benchmark queries need it.

---

## 4. Workflow state machine and what is persisted

```
RECEIVED ──claim──▶ ROUTED ─▶ RUNNING ─▶ VERIFYING ──PASS──▶ COMPLETED
                                  │            │
                                  │            ├─ FAIL + attempts left ─▶ RECOVERING ─▶ ROUTED (next attempt)
                                  │            ├─ FAIL + no attempts left ─▶ FAILED ("Attempt limit reached")
                                  │            └─ UNKNOWN / VERIFIER_ERROR (after optional retry) ─▶ PARTIAL
                                  └─ provider error ─▶ RECOVERING (next attempt) or FAILED at attempt cap

Any active state:
  ├─ cancel requested (cancelled = TRUE) ─▶ CANCELLED (checked before/after each external call)
  ├─ deadline < 1 s remaining ─▶ PARTIAL ("Deadline exhausted")
  ├─ budget cannot reserve next call ─▶ PARTIAL ("Insufficient token budget before provider call")
  ├─ provider reports usage above estimate ─▶ PARTIAL ("Provider reported usage above estimate")
  ├─ worker lease expires (crash) ─▶ INTERRUPTED (reserved tokens charged; never replayed)
  └─ unexpected internal error / no eligible model ─▶ FAILED
```

Verifier `VERIFIER_ERROR` may be retried once on the same candidate within the remaining time (recorded as a `VERIFIER_RETRY` event); the retry does not call the provider again and does not create a second attempt.

- `RECEIVED`: rows exist in `workflows`, `task_contracts`, `budget_ledger`, plus a `RECEIVED` event. Queue capacity is 8 for `status IN ('RECEIVED','ROUTED','RUNNING','VERIFYING','RECOVERING')` (checked under the `execution_mutex` row lock).
- Claim: `claimNext()` acquires the mutex, reaps expired leases, refuses to claim while another workflow holds an active claim (`worker_id IS NOT NULL` and non-terminal), then picks the oldest unowned `RECEIVED` row and sets `worker_id`, `lease_until = now + 5 min`, and a `CLAIMED` event. Only one workflow is active across the entire database.
- Every subsequent mutation calls `WorkflowPersistenceService.requireOwner` (`worker_id = this worker AND lease_until > now AND status active ... FOR UPDATE`) inside its transaction; losing the lease throws `Workflow lease lost` and the mutation rolls back.
- `beginAttempt`: `ROUTING` event, `ROUTED`, budget `reserved = reservation`, insert attempt (`RUNNING`), `RUNNING` event.
- Provider success: `reserved = 0`, `consumed += tokens`, attempt becomes `VERIFYING` with `latency_ms`, `used_tokens`, `candidate`, `artifact_sha256`; `model_profiles.calls/completed/latency_ms` increment.
- Provider failure: reservation charged (or actual usage reconciled), attempt `PROVIDER_ERROR`, `model_profiles.calls` increments, live `benchmark_runs` row, `PROVIDER_ERROR` event, status `RECOVERING` or terminal.
- Verification: insert `verification_results`, set attempt status to the outcome, `VERIFICATION` event, live `benchmark_runs` row, update `model_profiles.samples/passed` for `PASS`/`FAIL`.
- Terminal: any remaining `reserved` is moved to `consumed`, `status` and `result_text` are set, and a terminal event is written.
- Cancel: sets `cancelled = TRUE` only while the workflow is active; completed workflows are unchanged (the API returns `CANCEL_REQUESTED` as the response status and the stored state stays terminal). The worker observes the flag and transitions to `CANCELLED` without starting a new provider call.

---

## 5. Transaction and concurrency invariants

1. **No external calls in transactions.** `WorkflowExecutionService` calls providers and Docker outside `@Transactional`; `WorkflowPersistenceService` wraps only short database transitions.
2. **Single active workflow per database.** Enforced by `execution_mutex` row lock plus `activeCount()` check under that lock, and by claim fencing (`worker_id` + `lease_until`).
3. **Idempotency.** Submission locks the queue, looks up `idem_key`; an existing workflow with an equal contract returns the same id (HTTP 202); a differing contract raises 409 (`Idempotency conflict`). `WorkflowPersistenceService.existingContract` compares the stored `task_contracts` row field-by-field.
4. **Capacity.** Ordinary enqueue: pending count (all active statuses) must be < 8. Benchmark creation: pending + `2 × repetitions` must be ≤ 8. Failure is `IllegalStateException` → HTTP 429.
5. **Budget conservation.** `reserved` is set only while an attempt is in flight; every terminal transition zeroes it. `consumed` never decreases. A reservation can only be made if `consumed + reservation <= max_tokens`.
6. **Lease expiry.** Expired claims are converted to `INTERRUPTED` on the next claim cycle and their reservations are charged; no paid call is replayed automatically. The lease is 5 minutes from claim (fixed in `WorkflowRepository.claim`); ordinary task deadlines include queue wait, whereas benchmark trials get a deadline from claim time.
7. **Artifact integrity.** `candidate` and `artifact_sha256` are written together; every post-V3 candidate has a matching 64-hex hash.
8. **Evidence uniqueness.** One `verification_results` row per attempt (unique index V3).
9. **Benchmark trial ordering.** `benchmark_case` (round) and `benchmark_order` are assigned at creation; model order alternates each round; `nextQueued()` orders by `created_at, benchmark_case, benchmark_order, id`.

---

## 6. Enum values stored as text

| Column | Values |
| --- | --- |
| `workflows.status` | `RECEIVED`, `ROUTED`, `RUNNING`, `VERIFYING`, `RECOVERING`, `COMPLETED`, `FAILED`, `PARTIAL`, `CANCELLED`, `INTERRUPTED` |
| `attempts.status` | `RUNNING`, `VERIFYING`, `PROVIDER_ERROR`, `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR` |
| `verification_results.outcome` | `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR` |
| `benchmark_runs.outcome` | `PASS`, `FAIL`, `UNKNOWN`, `VERIFIER_ERROR`, `PROVIDER_ERROR` |
| `task_contracts.task_type` | `JAVA_SECOND_LARGEST`, `JAVA_PALINDROME`, `JAVA_ARRAY_SUM`, `JAVA_BALANCED_DELIMITERS`, `JAVA_ROTATE_RIGHT`, `JAVA_RUN_LENGTH_ENCODE` |
| `task_contracts.difficulty` | `EASY`, `MEDIUM` |
| `task_contracts.preference` | `QUALITY`, `SPEED`, `ECONOMY` |
| `task_contracts.privacy_mode` | `OFFLINE`, `ANY` |

Enums live in `com.govmesh.enums`; values are stored by `name()` and mapped back with `valueOf` in typed row mappers. Text columns (rather than DB enum types) keep migrations simple and portable between PostgreSQL and H2; API validation rejects unknown contract values before they reach SQL.

---

## 7. Integrity verification queries (PostgreSQL)

Queries 1–7 and 9 should return `0` on a healthy database; query 8 is a bounded-count check (`active_owned <= 1`, `pending <= 8`):

```sql
-- 1. Verification links and uniqueness
SELECT COUNT(*) AS duplicate_or_null_attempts
FROM (SELECT attempt_id FROM verification_results GROUP BY attempt_id HAVING COUNT(*) > 1) d;

-- 2. Orphan verification results
SELECT COUNT(*) AS orphan_verifications
FROM verification_results v LEFT JOIN attempts a ON a.id = v.attempt_id WHERE a.id IS NULL;

-- 3. Attempts/events/contracts/budget without a workflow parent
SELECT COUNT(*) AS orphan_attempts FROM attempts a LEFT JOIN workflows w ON w.id = a.workflow_id WHERE w.id IS NULL;
SELECT COUNT(*) AS orphan_events FROM execution_events e LEFT JOIN workflows w ON w.id = e.workflow_id WHERE w.id IS NULL;
SELECT COUNT(*) AS missing_contract FROM workflows w LEFT JOIN task_contracts t ON t.workflow_id = w.id WHERE t.workflow_id IS NULL;
SELECT COUNT(*) AS missing_budget FROM workflows w LEFT JOIN budget_ledger b ON b.workflow_id = w.id WHERE b.workflow_id IS NULL;

-- 4. Budget sanity (also enforced by budget_ledger_limits)
SELECT COUNT(*) AS budget_violations FROM budget_ledger
WHERE consumed < 0 OR reserved < 0 OR max_tokens <= 0 OR consumed > max_tokens;

-- 5. Terminal workflows must not hold reserved tokens
SELECT COUNT(*) AS reserved_on_terminal
FROM budget_ledger b JOIN workflows w ON w.id = b.workflow_id
WHERE b.reserved <> 0 AND w.status IN ('COMPLETED','FAILED','PARTIAL','CANCELLED','INTERRUPTED');

-- 6. Attempts that produced a candidate but lack a post-V3 artifact hash (legacy pre-V3 rows excepted)
SELECT COUNT(*) AS unhashed_candidates
FROM attempts
WHERE candidate IS NOT NULL AND artifact_sha256 IS NULL
  AND workflow_id IN (SELECT id FROM workflows WHERE created_at >= (SELECT installed_on FROM flyway_schema_history WHERE version = '3'));

-- 7. Malformed artifact hashes
SELECT COUNT(*) AS malformed_hashes FROM attempts
WHERE artifact_sha256 IS NOT NULL AND artifact_sha256 !~ '^[0-9a-f]{64}$';

-- 8. Queue invariant (informational counts): active_owned must be <= 1 and pending <= 8
SELECT COUNT(*) FILTER (WHERE worker_id IS NOT NULL) AS active_owned, COUNT(*) AS pending
FROM workflows WHERE status IN ('RECEIVED','ROUTED','RUNNING','VERIFYING','RECOVERING');

-- 9. Attempts that reached VERIFYING/PASS/FAIL without a verification row
SELECT COUNT(*) AS attempts_without_verification
FROM attempts a
WHERE a.status IN ('PASS','FAIL') AND NOT EXISTS (SELECT 1 FROM verification_results v WHERE v.attempt_id = a.id);
```

### Useful inspection queries

```sql
-- Recent workflows with budget and latest attempt
SELECT w.id, w.status, w.result_text, w.created_at, b.max_tokens, b.reserved, b.consumed,
       (SELECT COUNT(*) FROM attempts a WHERE a.workflow_id = w.id) AS attempts
FROM workflows w JOIN budget_ledger b ON b.workflow_id = w.id
ORDER BY w.created_at DESC LIMIT 20;

-- Attempt artifacts and hashes
SELECT a.workflow_id, a.attempt_no, a.model_id, a.status, a.latency_ms, a.used_tokens, a.artifact_sha256,
       (a.artifact_sha256 IS NOT NULL) AS hashed
FROM attempts a ORDER BY a.workflow_id, a.attempt_no;

-- Full trace for one workflow
SELECT id, event_type, details, created_at FROM execution_events WHERE workflow_id = '<id>' ORDER BY id;

-- Benchmark comparison trials and observed results
SELECT benchmark_batch, benchmark_case AS round, benchmark_order AS pos, forced_model, status, result_text
FROM workflows WHERE benchmark_batch = '<comparison-id>' ORDER BY benchmark_case, benchmark_order;

-- Model routing statistics
SELECT * FROM model_profiles ORDER BY model_id, difficulty;
```

In PowerShell, `psql` is not on `PATH`; call it by full path (`C:\Program Files\PostgreSQL\18\bin\psql.exe`). Keep the password in `config/db-local.properties` or the `PGPASSWORD` environment variable and never paste it into shared logs or docs.

```
psql -h localhost -U postgres -d global -c "select version, description, success from flyway_schema_history order by installed_rank;"
```

---

## 8. Operations, backup and reset

- **Startup:** Flyway validates and applies pending migrations before the web server begins accepting requests. A failed migration stops startup.
- **PostgreSQL backup / restore (local workstation):** stop the live server before a physical copy, or use `pg_dump -h localhost -U postgres -d global -Fc -f global.dump` and `pg_restore -h localhost -U postgres -d global --clean --if-exists global.dump`. Verify with the integrity queries in §7 after restore.
- **Do not use `flyway clean` on PostgreSQL.** The default configuration does not enable it; schema history must be preserved. If you intentionally rebuild a disposable local DB, drop and recreate the `global` database, then start the app to replay V1–V6.
- **Demo data:** H2 in-memory; restarting the demo process gives a clean schema with the four seeded model IDs and their profiles.
- **Least privilege:** the application DB role needs DDL rights for Flyway at startup (or migrations can be applied by a separate role beforehand with `spring.flyway.enabled=false`), plus SELECT/INSERT/UPDATE/DELETE on the tables above. It does not need superuser.
- **Retention:** workflows, attempts, verification results, events and benchmark runs are never deleted by the application. Prompts, candidate code and evidence are stored in plaintext; define a retention/deletion policy before holding sensitive prompts (see `docs/SECURITY_ASSESSMENT.md`, RES-08).

---

## 9. Related tests and documents

- `WorkflowPersistenceServiceTest` — transactional persistence, idempotency conflict, claim/lease ownership, artifact hash storage.
- `WorkflowApiIntegrationTest` — full HTTP lifecycle against an isolated H2 database: normal completion with `artifact_sha256` equal to SHA-256 of the candidate, recovery on `FAULT_FIRST`, insufficient budget `PARTIAL`, offline routing, idempotent replay/409, cancellation, comparison runs, SSE replay/terminal close, 404/400/406/405 error contracts.
- `BenchmarkServiceTest`, `RecoveryPolicyTest`, `ResourceBudgetServiceTest`, `VerifierTest`, `ModelRouterTest` — policy and routing units.
- `postman/GovMesh_MVP.postman_collection.json` — demo regression (69 request items; includes database-backed idempotency, cancel, trace, comparison, validation and security checks).
- `docs/SECURITY_ASSESSMENT.md` — full security assessment, including database-relevant risks (plaintext at rest, backup, lease replay).
