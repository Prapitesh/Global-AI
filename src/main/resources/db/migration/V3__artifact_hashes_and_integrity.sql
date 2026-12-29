-- V3: artifact integrity hashes and relational integrity hardening.
-- Legacy attempts created before V3 keep artifact_sha256 NULL; every new generated candidate is hashed.
ALTER TABLE attempts ADD COLUMN artifact_sha256 VARCHAR(64);
-- One verification result per attempt is an application invariant; enforce it in the database.
CREATE UNIQUE INDEX verification_results_attempt_idx ON verification_results(attempt_id);
CREATE INDEX attempts_model_idx ON attempts(model_id);
CREATE INDEX benchmark_runs_created_idx ON benchmark_runs(created_at);
CREATE INDEX benchmark_runs_model_idx ON benchmark_runs(model_id,task_type);
ALTER TABLE budget_ledger ADD CONSTRAINT budget_ledger_limits CHECK (max_tokens > 0 AND reserved >= 0 AND consumed >= 0);
