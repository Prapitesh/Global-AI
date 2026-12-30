# 3-5 Minute Demo Video Script + Trial-Run Checklist (GovMesh)

Short run order, concurrency facts, and judge Q&A: [PRESENTATION_RUNBOOK.md](PRESENTATION_RUNBOOK.md).

## Read this first: what is real vs simulated
- **Real mode (record this for "actual working")**: local backend with `--spring.profiles.active=live`, local Ollama models, and Docker running `eclipse-temurin:21-jdk`. Diagnostics shows `MODE: LIVE` / fixture false, Docker available, image present. Runs are real generation + real isolated verification.
- **Simulated demo (Render/Vercel public URL)**: runs the `render-demo` overlay (`govmesh.fixture=true`) because free Render has no Ollama/Docker. The UI shows a prominent `SIMULATED FIXTURE DEMO` banner and run pill. It demonstrates the control flow, queue, routing, planner/reviewer agent calls, persistence and evidence export, not model quality.
- **Real Proof tab (available on both the public fixture demo and local mode)**: replays checked-in real local runs (`simulated=false`) through `GET /api/evidence/real` — real workflow PASS, 4-strategy table, 6-contract table with the negative recovery result, labeled simulated proofs, environment, and raw JSON downloads. Say clearly: *"recorded real local run, replayed from checked-in JSON — not executed on Render."*
- **Important**: the `FAULT_FIRST` / `Bounded recovery` and `3-agent flow` presets are **fixture-only** (`FixtureAdapter`). In simulated mode they deterministically show FAIL -> reviewer -> PASS (and planner -> generator -> reviewer for 3-agent flow). In real mode a model may not fail that way or may not recover. Never present a fixture recovery run as a real model recovery. Label it "controlled simulation of the recovery state machine" or show real outcomes as they happen.
- Be explicit on screen/voiceover whenever a clip is simulated, sped up, or a cut. Judges reward honesty more than a polished but misleading demo.

## Pre-flight checklist (do 30 minutes before recording)
1. **Real local mode prerequisites**
   - Start Docker Desktop. Verify: `docker info` and `docker image ls eclipse-temurin:21-jdk` (pull with `docker pull eclipse-temurin:21-jdk` if missing).
   - Start Ollama. Verify installed tags: `ollama list` (included evidence used `llama3.2:3b` and `qwen2.5-coder:1.5b`).
   - Warm the models before recording: `ollama run llama3.2:3b "hi"` and `ollama run qwen2.5-coder:1.5b "hi"`, then exit.
   - Build once: `mvn -DskipTests package`.
   - Start the live server on a clean port:
     ```powershell
     java -jar target\global-ai-0.1.0.jar --spring.profiles.active=live --server.port=8092 `
       "--spring.datasource.url=jdbc:h2:mem:govmesh;MODE=PostgreSQL;DB_CLOSE_DELAY=-1" `
       --spring.datasource.driver-class-name=org.h2.Driver --spring.datasource.username=sa --spring.datasource.password= `
       --govmesh.fixture=false --govmesh.docker=true `
       --govmesh.ollama.model=llama3.2:3b --govmesh.ollama.coder-model=qwen2.5-coder:1.5b --govmesh.worker-enabled=true
     ```
   - Open `http://localhost:8092/` and confirm in Benchmarks -> Diagnostics: fixture false, Docker enabled/available true, image present true.
2. **Controlled recovery demo (fixture)**
   - Run `java -jar target\global-ai-0.1.0.jar --spring.profiles.active=demo` on port 8090, or open the public Render/Vercel simulated demo (tokenless; no bearer token is needed in `render-demo` fixture mode).
   - If you instead run a token-protected local/production server, paste its bearer token in **API access -> Bearer token** before recording, keep it masked, and never show it in the video or description.
3. **Concurrency for the demo**
   - The system executes ONE workflow at a time (single worker loop; no parallel model calls). Keep to two models: `qwen2.5-coder:1.5b` (coder/generator) and `llama3.2:3b` (other model/reviewer). The 4-strategy comparison is 4 sequential runs; with max 3 reps a two-model comparison is ≤8 queued runs. Let each batch finish before starting the next; do not submit overlapping benchmarks on stage.
3. **Clean stage**
   - Close notifications, bookmarks bar, unrelated tabs, terminals with secrets/logs, and any `.env`/DB password windows.
   - Set browser zoom to 110-125%, 1920x1080 or 1280x720, 16:9.
   - Have exported evidence files open in a clean folder/tab: `real-evidence-workflow.json`, `real-evidence-strategy.json`, `real-evidence-6tasks.json`, `evidence-controlled-recovery.json`, `evidence-budget-guard.json`, `evidence-postgres-migration.json`, `evidence-environment.json`.
   - Have a backup recording already saved.

## Recording setup
- Recorder: OBS Studio / Loom / ScreenPal; 1080p 30fps; microphone tested; cursor highlight on.
- Keep final video 3-5 minutes. Cut waiting time with jump cuts and say "sped up" if you compress time.
- Record 2-3 full rehearsals first; do not rely on a single take.
- Keep raw evidence JSON and workflow IDs so claims can be checked.

## Recommended 4:30 video flow
### 0:00-0:25 Hook / problem
"AI code generation is cheap. Trusting it is expensive. Teams need routing, independent verification, bounded recovery, and audit evidence, not just another chat box. GovMesh is a deterministic AI control plane that does exactly that."

### 0:25-1:00 Architecture and orchestration (show the Architecture tab)
Click **Architecture** in the sidebar and walk the flow diagram:
- Task + policy -> deterministic policy router -> optional **planner agent** (256-token cap, prefers a different model, advisory only) -> **generator agent** -> **Docker verifier** (sole pass/fail authority, `--network none`, read-only FS, CPU/memory/PID caps, no host fallback) -> evidence store.
- Recovery loop: only after a verified FAIL, a distinct **reviewer agent** runs if a retry remains; bounded by attempts, deadline, and one shared token ledger.
- Role cards make authority explicit: router selects, planner/reviewer advise, generator proposes, verifier decides, evidence store records.
Say the perspective: "Models propose. The verifier decides. Recovery is bounded. Every step is exportable."

### 1:00-2:10 Real working run (local live mode)
- Show Diagnostics briefly: fixture false, Docker available, image present.
- Run **Normal pass** (pick a contract that passed in your evidence, e.g. `JAVA_ARRAY_SUM` or `JAVA_SECOND_LARGEST`; use `ollama-coder` model if needed).
- Show: routing decision, generated Java source, attempt 1, independent verification `PASS` (not simulated), artifact SHA-256, status `COMPLETED`, latency/tokens.
- Click **Export JSON** and briefly show the downloaded evidence bundle (or show the file). Point out evidence fields and hashes.
- If recording only the public Render/Vercel demo, show the `SIMULATED FIXTURE DEMO` banner and run pill, call it a controlled simulated demo, and do not claim real generation/verification (real proof is the Real Proof tab replay + checked-in JSON).

### 2:10-2:55 Three-agent handoff + bounded recovery (label mode clearly)
- Option A (controlled simulation, reliable): in demo/fixture mode click **3-agent flow** preset (`PLAN_AND_REVIEW`), Execute. Show:
  - `AGENT_PLAN_STARTED` / `AGENT_PLAN`: planner model returns a bounded plan (`SIMULATED_PLAN` in fixture mode)
  - attempt 1 `FAIL: SIMULATED invalid candidate`
  - `RECOVERING` -> `AGENT_REVIEW_STARTED` (reviewer is a distinct model)
  - reviewer feedback recorded as untrusted suggestion
  - attempt 2 `PASS`, `COMPLETED`, planner/reviewer tokens and latency shown separately in agent handoffs.
  Say: "This is a controlled fixture run to demonstrate the planner -> generator -> verifier -> reviewer state machine; it is not evidence of real model recovery."
- Option B (real failure evidence): if a real run fails, show the actual failure and verifier evidence honestly; if no real recovery pass is captured, say so and point to the Real Proof tab / real 6-task evidence where bounded recovery showed no lift in that small sample. Do not stage a real model failure as if the fixture preset produced it.

### 2:55-3:45 Guardrails + real recorded evidence
- Show **Budget guard** preset -> `PARTIAL` before provider call ("Insufficient token budget before provider call").
- Optionally show **Offline routing** gate or diagnostics.
- Open **Real Proof** tab. Point at the "recorded real local run" label and `fixture mode: no`, then read the actual numbers:
  - Real workflow: `COMPLETED`, verifier `PASS`, Ollama + Docker, artifact SHA-256 shown.
  - `real-evidence-strategy.json`: local Ollama+Docker, 1 task x 1 rep: adaptive-router 1/1 (8448 ms), adaptive+recovery 1/1 (6131 ms, reviewer calls 0), llama3.2 0/1 (33416 ms), qwen2.5-coder 1/1 (7135 ms).
  - `real-evidence-6tasks.json`: qwen2.5-coder 3/6 in both modes; llama3.2 0/6 (5 failed + 1 inconclusive in recovery mode); no recovery lift observed. Say: "Small fixed-contract sample; this is honest negative evidence, not a general quality claim."
  - If `real-evidence-6tasks-3reps.json` is present, quote its 3-repetition numbers from the same table instead and say they are 3 reps of the same fixed self-authored contracts.
- Open Benchmarks: run/show the **4-strategy comparison** (in fixture/demo label as simulated; in live mode show real rows if run).

### 3:45-4:20 Reliability, security, provenance
- Mention security: bearer auth on API, loopback default, rate limits, 16 KiB body caps, Origin guard, sanitized errors, no secrets in evidence; production HSTS.
- Mention provenance: `evidence-environment.json` (model/image digests, versions), `evidence-postgres-migration.json` (V1-V7 applied on postgres:17), tests `mvn test` (report the current run; update this number after the final test run).
- Show diagnostics evidence-boundary panel: simulated fixtures vs real provider/verifier vs calibration/profile observations are separated.
- Mention scale/commercial honesty: beachhead is platform/AI-infra teams in regulated or cost-sensitive orgs; today is single-tenant, sequential, queue 8; worker-pool/verifier-pool path is documented as roadmap in `docs/SCALE_AND_COMMERCIAL.md`, not claimed built.

### 4:20-4:45 Limits and close
- Limits: fixed Java contracts (6), small samples, not arbitrary-task correctness or proven universal router; reviewer bounded and advisory; Docker isolation is defense-in-depth, not a certified sandbox; public Render demo is simulated because free tier lacks Ollama/Docker.
- Close: "AI code generation is cheap; trusting it is expensive. GovMesh makes it governable: deterministic routing, isolated verification, bounded 3-agent recovery, and exportable evidence."
- End card: GitHub repo URL, live demo URL, evidence file paths, note which mode is simulated.

## Trial-run / acceptance checklist (must all pass before publishing)
- [ ] Two consecutive local real runs complete: one normal PASS and one failure (or documented real outcome) without restarting app; no errors in logs.
- [ ] Real run Diagnostics shows fixture false and Docker available true.
- [ ] The demo/fixture clip is clearly labeled `SIMULATED FIXTURE` (banner + pill); no claim that fixture numbers are real model results; Real Proof is described as "recorded real local run, replayed from JSON".
- [ ] Video length 3-5 minutes, audio clear, 1080p, no dead air > 3s, no secrets/tokens/passwords visible.
- [ ] Every number spoken matches a JSON evidence file in the repo.
- [ ] Export JSON works and file contains workflow id, attempts, verification, artifact hash, manifest/diagnostics.
- [ ] Rate limits/budget guard shown or described accurately.
- [ ] Backup recording and backup evidence files exist offline.
- [ ] Submission has: video URL (public/unlisted YouTube), GitHub repo URL, live demo URL + access instructions (public simulated demo needs no token; list a token only if you link a token-protected server), evidence file list, honest limitations.

## Fallback if live recording fails
1. Use the pre-recorded backup take; do not fake live output.
2. If Ollama is slow, trim the wait and add a "sped up / cut" caption; keep the original raw evidence JSON.
3. If Docker is unavailable, say so and show the existing real evidence JSON + fixture flow separately; never label UNKNOWN verification as PASS.
