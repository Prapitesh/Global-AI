# Reference Designs and Evaluation Practices

These public works informed design choices and evaluation practices. GovMesh is an independent MVP; it does not include copied source code from these projects, and it is not affiliated with their authors.

| Reference | License / type | Relevant design lesson |
| --- | --- | --- |
| [RouteLLM](https://github.com/lm-sys/RouteLLM) | Apache-2.0 repository | Treat routing as an evaluated quality/cost trade-off. Compare against fixed-model baselines and keep calibration separate from evaluation. |
| [RouteLLM: Learning to Route LLMs with Preference Data](https://arxiv.org/abs/2406.18665) | Research paper | A learned router is a different approach from GovMesh's deterministic preference-weighted score; the paper's results are not GovMesh results. |
| [Reflexion](https://github.com/noahshinn/reflexion) | MIT repository; NeurIPS 2023 paper | Execution feedback can guide bounded retries. GovMesh uses fixed test evidence and a capped retry loop, not Reflexion's full agent/memory method. |
| [Piston](https://github.com/engineer-man/piston) | MIT repository | Code execution should be a separate, resource-limited service boundary. GovMesh currently uses a restricted Docker invocation for its narrow Java contracts. |
| [SWE-bench](https://github.com/SWE-bench/SWE-bench) | MIT repository / benchmark | Reproducible evaluation needs fixed tasks, tests, and explicit outcomes. GovMesh's six fixed Java contracts are much narrower and are not SWE-bench comparable. |

## What this means for GovMesh

- Report actual samples, outcomes, latency, and token observations; do not infer general model quality from a tiny smoke test.
- Keep fixture results conspicuously labeled as simulated and separate from real provider evidence.
- Publish model IDs/configuration and benchmark task definitions alongside exports so results can be interpreted later.
- Treat offline restrictions and budget gates as enforceable policy, not suggestions supplied by a model.
- Keep security claims narrow: container controls are defense in depth, not proof that arbitrary hostile code is safe.

No prior Devpost winner is cited here. A winner claim needs a verified project page and year/category; a superficially similar product is not evidence that the project won.
