-- V4: opt-in, bounded reviewer-agent recovery.
ALTER TABLE task_contracts ADD COLUMN orchestration_mode VARCHAR(32) NOT NULL DEFAULT 'SINGLE_MODEL';
CREATE TABLE workflow_agent_calls (
    id VARCHAR(36) PRIMARY KEY,
    workflow_id VARCHAR(36) NOT NULL REFERENCES workflows(id),
    role VARCHAR(24) NOT NULL,
    model_id VARCHAR(40) NOT NULL REFERENCES model_registry(id),
    status VARCHAR(24) NOT NULL,
    tokens INT,
    latency_ms BIGINT,
    details TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX workflow_agent_calls_workflow_idx ON workflow_agent_calls(workflow_id,created_at);
