# 3–5 Minute Demo Video Script (GovMesh)

## 0:00–0:20 — Hook
"AI code generation is easy to produce and expensive to trust. GovMesh is a deterministic control plane that routes, verifies in Docker, and recovers with bounded agent review — with auditable evidence."

## 0:20–1:10 — Architecture (one screen)
Show dashboard Architecture panel.
- Control plane (API + durable queue/state)
- Router/policy (quality/speed/economy/reliability + cold-start + offline gate)
- Provider adapters (local Ollama default)
- Isolated verifier (Docker, --network none, limits)
- Bounded recovery (reviewer only after failed verification)
- Audit/evidence store (JSON export)

## 1:10–2:10 — Live run (normal)
Run "Normal pass" preset. Show:
- routing decision
- verification PASS
- budget/latency
- export evidence JSON

## 2:10–3:10 — Failure + bounded recovery
Run "Bounded recovery" preset (controlled FAULT_FIRST).
Show:
- attempt 1 FAIL (independent verifier)
- reviewer agent called (bounded)
- attempt 2 PASS
- final status COMPLETED
Point out: "verifier is the authority; reviewer is advisory."

## 3:10–4:00 — Measured comparison
Open Benchmarks. Run "4-strategy comparison" (or show saved results).
Show fixed A/B vs adaptive router vs adaptive+recovery, first/final pass, median latency, reviewer overhead.
Be honest: "small sample, fixed contracts; not general coding-quality proof."

## 4:00–4:40 — Guardrails / evidence
Show budget guard (PARTIAL before provider call) and diagnostics panel.
Show evidence files: real workflow, 4-strategy, 6-task, controlled recovery, postgres migration, environment manifest.

## 4:40–5:00 — Close
"GovMesh makes AI coding workflows measurable and governable: deterministic routing, isolated verification, bounded recovery, and audit-ready evidence."
