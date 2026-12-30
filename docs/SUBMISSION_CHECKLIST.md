# Zyrelyx Global AI Hackathon — Submission Checklist (GovMesh)

Deadline: **Dec 31, 2026 8:45 PM IST** (Dec 31, 2026 15:15:00 UTC). Submit on Devpost before deadline.

## Required submission items (Devpost)

| Requirement | Status | Evidence / link |
|---|---|---|
| **Working build & live deployment** (functional agent/multi-agent/autonomous app, live or inspectable; not just slides/mockup) | READY (fixture public demo) + REAL local mode documented | Public demo: https://govmesh-ai-frontend.vercel.app/ (Vercel) / https://govmesh-ai-backend.onrender.com/ (Render). Public mode is fixture-only (no Ollama/Docker on free Render) and clearly labeled `SIMULATED FIXTURE`. Real non-fixture mode runs locally with Ollama+Docker (`live` profile). |
| **Source code / repository access** (clean modular code + architecture showing models/tools/APIs/state/memory wiring) | READY | GitHub: https://github.com/Prapitesh/Global-AI (master). Architecture: `docs/ARCHITECTURE.md`. Code: `src/main/java/com/govmesh/*` (controller/service/repository/provider/verification/routing/security). |
| **Technical walkthrough video** (end-to-end run, inputs/tools, real workflow execution) | PENDING (user action) | Record 3–5 min video using `docs/DEMO_VIDEO_SCRIPT.md` + `docs/PRESENTATION_RUNBOOK.md`. Show real local PASS (Ollama+Docker, `simulated=false`) and/or deployed fixture 3-agent flow + Real Proof tab. Upload (YouTube/Loom) and add link to Devpost. |
| **Architecture & setup summary** (design, model/tool integrations, error/edge-case handling, how to test/run) | READY | `README.md` (run/test/setup), `docs/ARCHITECTURE.md` (design/wiring/state), `docs/SCALE_AND_COMMERCIAL.md` (now/future), `docs/SECURITY_ASSESSMENT.md` (hardening), `docs/DATABASE.md`. |

## Devpost form fields (copy-ready)

- **Project name:** GovMesh — AI Control Plane
- **Tagline:** AI code generation is cheap. Trusting it is expensive.
- **Description / story:** paste from `docs/DEVPOST_SUBMISSION.md` (review numbers before final submit).
- **Try it out links:** https://govmesh-ai-frontend.vercel.app/ and https://govmesh-ai-backend.onrender.com/
- **Repository:** https://github.com/Prapitesh/Global-AI
- **Video:** (add uploaded walkthrough URL)
- **Built with:** Java 21, Spring Boot 3.5.7, Spring JDBC, Flyway, H2, PostgreSQL 17, Docker, Ollama (llama3.2:3b, qwen2.5-coder:1.5b), vanilla JavaScript/CSS/HTML, Maven, Render, Vercel, PowerShell.

## How judges can test (include in Devpost)

### Public simulated demo (no token, no local setup)
1. Open https://govmesh-ai-frontend.vercel.app/ (free Render may cold-start ~50s).
2. Confirm the **SIMULATED FIXTURE DEMO** banner.
3. Console → **3-agent flow** preset → **Execute workflow**. Observe planner agent call, attempt 1 FAIL (fixture), reviewer agent call, attempt 2 PASS, COMPLETED, trace/events.
4. **Real Proof** tab: recorded real local Ollama+Docker evidence (`simulated=false`), 4-strategy comparison, 6-task baseline/recovery table (negative recovery result shown as-is), raw JSON downloads.
5. **Architecture** tab: control-plane flow, role authority, guardrails, now-vs-future scale path.
6. **Benchmarks**: run 4-strategy comparison (simulated on public demo) and export JSON.

### Local real non-fixture run (real proof)
Prereqs: Java 21, Maven, Docker Desktop running, `eclipse-temurin:21-jdk` pulled, Ollama running with `llama3.2:3b` and `qwen2.5-coder:1.5b`.
```powershell
git clone https://github.com/Prapitesh/Global-AI.git
cd Global-AI
.\demo.ps1   # simulated local UI at http://localhost:8090/
```
Real mode:
```powershell
mvn -o -DskipTests package
java -jar target\global-ai-0.1.0.jar --spring.profiles.active=live --server.port=8091 `
  --spring.datasource.url="jdbc:h2:mem:govmeshreal;MODE=PostgreSQL;DB_CLOSE_DELAY=-1" `
  --spring.datasource.driver-class-name=org.h2.Driver --spring.datasource.username=sa --spring.datasource.password= `
  --govmesh.fixture=false --govmesh.docker=true `
  --govmesh.ollama.model=llama3.2:3b --govmesh.ollama.coder-model=qwen2.5-coder:1.5b --govmesh.worker-enabled=true
# open http://127.0.0.1:8091/
```
Run **Normal pass** / **3-agent flow** and export JSON. Diagnostics must show fixture=false, Docker available, Java image present.

## Evidence to include / cite
- `real-evidence-workflow.json` — real non-fixture local run (Ollama+Docker, PASS).
- `real-evidence-strategy.json` — real 4-strategy comparison (small sample).
- `real-evidence-6tasks.json` — real 6-contract baseline vs recovery, 1 rep (no recovery lift observed).
- `real-evidence-6tasks-3reps.json` — 3-rep run (include only when complete; in progress at time of writing).
- `real-evidence-plan-review.json` — real PLAN_AND_REVIEW run (capture after eval finishes; pending).
- `evidence-controlled-recovery.json`, `evidence-budget-guard.json` — simulated control-flow/guard proofs (labeled).
- `evidence-public-demo.json` — tokenless Render/Vercel deployment check.
- `evidence-environment.json` — tool/model/image provenance.
- `evidence-postgres-migration.json` — Flyway V1–V7 on PostgreSQL 17.

## Integrity / rules checklist
- [x] Core code built during submission window (project history in repo).
- [x] Third-party components credited (README/Devpost references section; no copied code).
- [x] No fabricated metrics: real vs simulated evidence labeled; negative recovery result reported.
- [x] Live/inspectable deployment provided (Render/Vercel fixture demo) + local real run instructions.
- [x] Repo contains source + docs + setup.
- [ ] Walkthrough video uploaded.
- [ ] Devpost submission published before deadline.
- [ ] Final evidence numbers in Devpost match the final JSON files.

## Final pre-submit checks
- [ ] 3-rep eval complete and included (or explicitly marked partial/not used).
- [ ] Real PLAN_AND_REVIEW evidence captured and included.
- [ ] Render/Vercel links working; `/api/evidence/real` returns replay.
- [ ] Demo video link works.
- [ ] README/Devpost links and numbers are consistent.
- [ ] Submission is public/visible on Devpost.
