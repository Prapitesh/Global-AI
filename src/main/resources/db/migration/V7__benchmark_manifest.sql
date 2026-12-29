CREATE TABLE IF NOT EXISTS benchmark_batches (
  id VARCHAR(36) PRIMARY KEY,
  owner_id VARCHAR(100),
  task_type VARCHAR(50) NOT NULL,
  prompt_sha256 VARCHAR(64) NOT NULL,
  max_tokens INT NOT NULL,
  max_attempts INT NOT NULL,
  timeout_ms INT NOT NULL,
  orchestration_mode VARCHAR(30) NOT NULL,
  fixture BOOLEAN NOT NULL,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS benchmark_batches_owner_idx ON benchmark_batches(owner_id,created_at);
