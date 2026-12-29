CREATE TABLE execution_mutex (id INT PRIMARY KEY);
INSERT INTO execution_mutex(id) VALUES (1);
ALTER TABLE workflows ADD COLUMN worker_id VARCHAR(36);
ALTER TABLE workflows ADD COLUMN lease_until TIMESTAMP;
ALTER TABLE workflows ADD COLUMN forced_model VARCHAR(40);
ALTER TABLE workflows ADD COLUMN benchmark_batch VARCHAR(36);
ALTER TABLE workflows ADD COLUMN benchmark_case INT;
ALTER TABLE workflows ADD COLUMN benchmark_order INT;
CREATE INDEX workflows_queue_idx ON workflows(status,created_at);
CREATE INDEX workflows_batch_idx ON workflows(benchmark_batch,benchmark_case);
CREATE INDEX execution_events_cursor_idx ON execution_events(workflow_id,id);
-- Only V1 in-flight rows have no owner; prevent replaying an already-paid call.
UPDATE workflows SET status='INTERRUPTED', result_text='Interrupted during upgrade' WHERE status IN ('RUNNING','ROUTED','VERIFYING','RECOVERING');
UPDATE budget_ledger SET consumed=consumed+reserved,reserved=0 WHERE workflow_id IN (SELECT id FROM workflows WHERE status='INTERRUPTED') AND reserved>0;
