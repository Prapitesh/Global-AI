ALTER TABLE attempts ADD COLUMN input_tokens INT;
ALTER TABLE attempts ADD COLUMN output_tokens INT;
ALTER TABLE attempts ADD COLUMN estimated_cost_usd DECIMAL(20,10);
ALTER TABLE attempts ADD COLUMN pricing_as_of DATE;

ALTER TABLE workflow_agent_calls ADD COLUMN input_tokens INT;
ALTER TABLE workflow_agent_calls ADD COLUMN output_tokens INT;
ALTER TABLE workflow_agent_calls ADD COLUMN estimated_cost_usd DECIMAL(20,10);
ALTER TABLE workflow_agent_calls ADD COLUMN pricing_as_of DATE;

ALTER TABLE benchmark_runs ADD COLUMN input_tokens INT;
ALTER TABLE benchmark_runs ADD COLUMN output_tokens INT;
ALTER TABLE benchmark_runs ADD COLUMN estimated_cost_usd DECIMAL(20,10);
ALTER TABLE benchmark_runs ADD COLUMN pricing_as_of DATE;
