ALTER TABLE workflows ADD COLUMN owner_id VARCHAR(64) NOT NULL DEFAULT 'legacy';
CREATE INDEX workflows_owner_created_idx ON workflows(owner_id,created_at);
ALTER TABLE benchmark_runs ADD COLUMN workflow_id VARCHAR(36) REFERENCES workflows(id);
CREATE INDEX benchmark_runs_workflow_idx ON benchmark_runs(workflow_id);
